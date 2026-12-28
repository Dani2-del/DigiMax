package com.Servicio.Acceso.service;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import com.Servicio.Acceso.model.AccountRecoveryChallenge;
import com.Servicio.Acceso.model.RecoveryEmailClaim;
import com.Servicio.Acceso.model.RecoveryEmailRequest;
import com.Servicio.Acceso.model.Usuario;
import com.Servicio.Acceso.repository.AccountRecoveryChallengeRepository;
import com.Servicio.Acceso.repository.RecoveryEmailClaimRepository;
import com.Servicio.Acceso.repository.RecoveryEmailRequestRepository;
import com.Servicio.Acceso.repository.UsuarioRepository;

@Service
public class RecoveryEmailService {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int VERIFICATION_MINUTES = 10;
    private static final int REQUEST_HOURS = 24;
    private static final int RECOVERY_MINUTES = 15;
    private static final int MAX_ATTEMPTS = 5;
    private static final int RESEND_SECONDS = 60;
    private static final int MAX_RECOVERY_EMAIL_REQUESTS_PER_HOUR = 5;

    private final UsuarioRepository users;
    private final RecoveryEmailClaimRepository claims;
    private final RecoveryEmailRequestRepository requests;
    private final AccountRecoveryChallengeRepository challenges;
    private final PasswordEncoder passwordEncoder;
    private final EmailService emailService;
    private final SecurityActivityService activity;
    private final SecurityAlertService alerts;

    public RecoveryEmailService(UsuarioRepository users, RecoveryEmailClaimRepository claims,
            RecoveryEmailRequestRepository requests, AccountRecoveryChallengeRepository challenges,
            PasswordEncoder passwordEncoder, EmailService emailService,
            SecurityActivityService activity, SecurityAlertService alerts) {
        this.users = users;
        this.claims = claims;
        this.requests = requests;
        this.challenges = challenges;
        this.passwordEncoder = passwordEncoder;
        this.emailService = emailService;
        this.activity = activity;
        this.alerts = alerts;
    }

    public Overview overview(String userId) {
        String recoveryEmail = claims.findByUsuarioId(userId).map(RecoveryEmailClaim::getEmail).orElse(null);
        RequestSummary ownRequest = requests
                .findFirstByRequesterUserIdAndRequestExpiresAtAfterOrderByCreatedAtDesc(userId, Instant.now())
                .map(this::summary)
                .orElse(null);
        List<ConsentSummary> incoming = consentRequests(userId);
        return new Overview(recoveryEmail, ownRequest, incoming);
    }

    public RequestResult request(String requesterUserId, String suppliedEmail) {
        String email = normalize(suppliedEmail);
        if (!validEmail(email)) return new RequestResult(null, "INVALID_EMAIL");
        if (claims.findByUsuarioId(requesterUserId).isPresent()) {
            return new RequestResult(null, "ALREADY_CONFIGURED");
        }

        Usuario requester = users.findById(requesterUserId).orElse(null);
        if (requester == null) return new RequestResult(null, "ACCOUNT_NOT_FOUND");
        if (email.equals(normalize(requester.getCorreo()))) return new RequestResult(null, "INVALID_EMAIL");

        RecoveryEmailClaim existingClaim = claims.findById(email).orElse(null);
        if (existingClaim != null && !requesterUserId.equals(existingClaim.getUsuarioId())) {
            return new RequestResult(null, "EMAIL_UNAVAILABLE");
        }

        Instant now = Instant.now();
        RecoveryEmailRequest previous = requests
                .findFirstByRequesterUserIdAndRequestExpiresAtAfterOrderByCreatedAtDesc(requesterUserId, now)
                .orElse(null);
        if (previous != null && email.equals(previous.getRecoveryEmail()) && !previous.isConsentRejected()) {
            synchronizeEmailOwner(previous);
            if (previous.isConsentRejected()) {
                requests.save(previous);
                return new RequestResult(previous.getId(), "EMAIL_UNAVAILABLE");
            }
            if (previous.isEmailVerified()) {
                if (previous.isConsentRequired() && !previous.isConsentApproved()
                        && resendAllowed(previous, now)) {
                    sendConsentRequest(previous, requester, now);
                }
                return summaryResult(previous);
            }
            if (previous.getVerificationExpiresAt() != null
                    && previous.getVerificationExpiresAt().isAfter(now)) {
                return summaryResult(previous);
            }
            if (!resendAllowed(previous, now)) return summaryResult(previous);
            if (previous.isConsentRequired()) sendConsentRequest(previous, requester, now);
            else issueVerification(previous, requester, now);
            requests.save(previous);
            return summaryResult(previous);
        }

        if (previous != null && !previous.isConsentRejected()) {
            previous.setConsentRejected(true);
            previous.setVerificationCodeHash(null);
            requests.save(previous);
        }

        Instant hourAgo = now.minus(Duration.ofHours(1));
        if (requests.countByRecoveryEmailAndCreatedAtAfter(email, hourAgo)
                    >= MAX_RECOVERY_EMAIL_REQUESTS_PER_HOUR
                || requests.countByRequesterUserIdAndCreatedAtAfter(requesterUserId, hourAgo)
                    >= MAX_RECOVERY_EMAIL_REQUESTS_PER_HOUR) {
            return new RequestResult(null, "RATE_LIMITED");
        }

        Usuario recipient = users.findByCorreoIgnoreCase(email).orElse(null);
        if (recipient != null && requesterUserId.equals(recipient.getId())) {
            return new RequestResult(null, "INVALID_EMAIL");
        }

        RecoveryEmailRequest created = new RecoveryEmailRequest();
        created.setId(UUID.randomUUID().toString());
        created.setRequesterUserId(requesterUserId);
        created.setRequesterName(displayName(requester));
        created.setRequesterEmail(requester.getCorreo());
        created.setRecoveryEmail(email);
        created.setCreatedAt(now);
        created.setRequestExpiresAt(now.plus(Duration.ofHours(REQUEST_HOURS)));
        created.setConsentRequired(recipient != null);
        created.setConsentApproved(recipient == null);
        created.setRecipientUserId(recipient == null ? null : recipient.getId());
        requests.save(created);
        issueVerification(created, requester, now);
        requests.save(created);
        return summaryResult(created);
    }

    public RequestResult verify(String requesterUserId, String requestId, String code) {
        RecoveryEmailRequest request = requests.findById(requestId)
                .filter(item -> requesterUserId.equals(item.getRequesterUserId()))
                .orElse(null);
        if (request == null || request.isConsentRejected()
                || request.getRequestExpiresAt() == null
                || !request.getRequestExpiresAt().isAfter(Instant.now())) {
            return new RequestResult(requestId, "EXPIRED");
        }
        if (request.isConsentRequired() && !request.isConsentApproved()) {
            return new RequestResult(requestId, "PENDING_CONSENT");
        }
        if (request.isEmailVerified()) return completeOrWait(request);
        Instant now = Instant.now();
        if (request.getVerificationExpiresAt() == null || !request.getVerificationExpiresAt().isAfter(now)) {
            return new RequestResult(requestId, "CODE_EXPIRED");
        }
        if (request.getVerificationAttempts() >= MAX_ATTEMPTS) {
            return new RequestResult(requestId, "LOCKED");
        }
        if (!StringUtils.hasText(code) || request.getVerificationCodeHash() == null
                || !passwordEncoder.matches(code.trim(), request.getVerificationCodeHash())) {
            request.setVerificationAttempts(request.getVerificationAttempts() + 1);
            if (request.getVerificationAttempts() >= MAX_ATTEMPTS) {
                request.setVerificationCodeHash(null);
                request.setVerificationExpiresAt(null);
            }
            requests.save(request);
            return new RequestResult(requestId, "INVALID_CODE");
        }

        request.setEmailVerified(true);
        request.setVerificationCodeHash(null);
        request.setVerificationExpiresAt(null);
        requests.save(request);
        return completeOrWait(request);
    }

    public List<ConsentSummary> consentRequests(String recipientUserId) {
        return requests
                .findByRecipientUserIdAndConsentRequiredTrueAndConsentApprovedFalseAndConsentRejectedFalseAndRequestExpiresAtAfterOrderByCreatedAtDesc(
                        recipientUserId, Instant.now())
                .stream()
                .map(request -> new ConsentSummary(request.getId(), request.getRequesterName(),
                        request.getRecoveryEmail(), request.getCreatedAt()))
                .toList();
    }

    public RequestResult decide(String recipientUserId, String requestId, boolean approved, String code) {
        RecoveryEmailRequest request = requests.findById(requestId)
                .filter(item -> recipientUserId.equals(item.getRecipientUserId()) && item.isConsentRequired())
                .orElse(null);
        if (request == null || request.isConsentRejected()
                || request.getRequestExpiresAt() == null
                || !request.getRequestExpiresAt().isAfter(Instant.now())) {
            return new RequestResult(requestId, "EXPIRED");
        }
        Usuario currentOwner = users.findByCorreoIgnoreCase(request.getRecoveryEmail()).orElse(null);
        if (currentOwner == null || !recipientUserId.equals(currentOwner.getId())) {
            synchronizeEmailOwner(request);
            requests.save(request);
            if (request.isConsentRejected()) {
                return new RequestResult(requestId, "EMAIL_UNAVAILABLE");
            }
            return new RequestResult(requestId, request.isConsentRequired()
                    ? "PENDING_CONSENT" : "PENDING_VERIFICATION");
        }
        if (!approved) {
            request.setConsentRejected(true);
            request.setVerificationCodeHash(null);
            request.setVerificationExpiresAt(null);
            requests.save(request);
            activity.recordLoginForUserId(recipientUserId, "RECOVERY_EMAIL_REQUEST_REJECTED",
                    "Se rechazó una solicitud para usar este correo como recuperación.");
            notifyUser(request.getRequesterUserId(),
                    "El titular del correo rechazó la solicitud de recuperación.");
            return new RequestResult(requestId, "REJECTED");
        }

        Instant now = Instant.now();
        if (request.getVerificationAttempts() >= MAX_ATTEMPTS) {
            return new RequestResult(requestId, "LOCKED");
        }
        if (request.getVerificationExpiresAt() == null
                || !request.getVerificationExpiresAt().isAfter(now)) {
            return new RequestResult(requestId, "CODE_EXPIRED");
        }
        if (!StringUtils.hasText(code) || request.getVerificationCodeHash() == null
                || !passwordEncoder.matches(code.trim(), request.getVerificationCodeHash())) {
            request.setVerificationAttempts(request.getVerificationAttempts() + 1);
            if (request.getVerificationAttempts() >= MAX_ATTEMPTS) {
                request.setVerificationCodeHash(null);
                request.setVerificationExpiresAt(null);
            }
            requests.save(request);
            return new RequestResult(requestId, "INVALID_CODE");
        }
        request.setEmailVerified(true);
        request.setVerificationCodeHash(null);
        request.setVerificationExpiresAt(null);
        request.setConsentApproved(true);
        requests.save(request);
        activity.recordLoginForUserId(recipientUserId, "RECOVERY_EMAIL_REQUEST_APPROVED",
                "Se aprobó una solicitud para usar este correo como recuperación.");
        notifyUser(request.getRequesterUserId(),
                "El titular del correo aprobó su uso como correo de recuperación.");
        return completeOrWait(request);
    }

    public void requestAccountRecovery(String suppliedEmail) {
        String email = normalize(suppliedEmail);
        RecoveryEmailClaim claim = claims.findById(email).orElse(null);
        if (claim == null) return;
        Usuario user = users.findById(claim.getUsuarioId()).orElse(null);
        if (user == null || !user.isActivo() || !user.isVerificado()) return;

        Instant now = Instant.now();
        AccountRecoveryChallenge challenge = challenges.findById(email)
                .orElseGet(AccountRecoveryChallenge::new);
        if (challenge.getRequestedAt() != null
                && challenge.getRequestedAt().plusSeconds(RESEND_SECONDS).isAfter(now)) return;

        String code = generateCode();
        challenge.setRecoveryEmail(email);
        challenge.setUserId(user.getId());
        challenge.setCodeHash(passwordEncoder.encode(code));
        challenge.setExpiresAt(now.plus(Duration.ofMinutes(RECOVERY_MINUTES)));
        challenge.setRequestedAt(now);
        challenge.setAttempts(0);
        challenges.save(challenge);
        try {
            emailService.enviarCodigoRecuperacion(email, displayName(user), code);
        } catch (MailDeliveryException exception) {
            challenge.setCodeHash(null);
            challenge.setExpiresAt(null);
            challenges.save(challenge);
            throw exception;
        }
    }

    public Optional<AccountRecoveryResult> verifyAccountRecovery(String suppliedEmail, String code) {
        String email = normalize(suppliedEmail);
        AccountRecoveryChallenge challenge = challenge(email, code, true).orElse(null);
        if (challenge == null) return Optional.empty();
        return users.findById(challenge.getUserId())
                .map(user -> new AccountRecoveryResult(user.getCorreo(), displayName(user)));
    }

    public Optional<AccountRecoveryResult> resetPasswordByRecoveryEmail(
            String suppliedEmail, String code, String newPassword) {
        if (newPassword == null || newPassword.length() < 8 || newPassword.length() > 128) {
            return Optional.empty();
        }
        String email = normalize(suppliedEmail);
        AccountRecoveryChallenge challenge = challenge(email, code, true).orElse(null);
        if (challenge == null) return Optional.empty();
        Usuario user = users.findById(challenge.getUserId()).orElse(null);
        if (user == null || !user.isActivo() || !user.isVerificado()) return Optional.empty();
        user.setPasswordHash(passwordEncoder.encode(newPassword));
        users.save(user);
        challenges.delete(challenge);
        return Optional.of(new AccountRecoveryResult(user.getCorreo(), displayName(user)));
    }

    private Optional<AccountRecoveryChallenge> challenge(
            String email, String code, boolean countFailures) {
        RecoveryEmailClaim claim = claims.findById(email).orElse(null);
        AccountRecoveryChallenge challenge = challenges.findById(email).orElse(null);
        if (claim == null || challenge == null || !claim.getUsuarioId().equals(challenge.getUserId())
                || challenge.getAttempts() >= MAX_ATTEMPTS || challenge.getExpiresAt() == null
                || !challenge.getExpiresAt().isAfter(Instant.now())) {
            return Optional.empty();
        }
        if (StringUtils.hasText(code) && challenge.getCodeHash() != null
                && passwordEncoder.matches(code.trim(), challenge.getCodeHash())) {
            return Optional.of(challenge);
        }
        if (countFailures) {
            challenge.setAttempts(challenge.getAttempts() + 1);
            if (challenge.getAttempts() >= MAX_ATTEMPTS) {
                challenge.setCodeHash(null);
                challenge.setExpiresAt(null);
            }
            challenges.save(challenge);
        }
        return Optional.empty();
    }

    private RequestResult completeOrWait(RecoveryEmailRequest request) {
        synchronizeEmailOwner(request);
        if (request.isConsentRejected()) {
            requests.save(request);
            return new RequestResult(request.getId(), "EMAIL_UNAVAILABLE");
        }
        if (request.isConsentRequired() && !request.isConsentApproved()) {
            requests.save(request);
            return new RequestResult(request.getId(), "PENDING_CONSENT");
        }
        if (!request.isEmailVerified()) {
            return new RequestResult(request.getId(), "PENDING_VERIFICATION");
        }
        if (!createClaim(request)) {
            return new RequestResult(request.getId(), "EMAIL_UNAVAILABLE");
        }
        requests.save(request);
        activity.recordLoginForUserId(request.getRequesterUserId(), "RECOVERY_EMAIL_ADDED",
                "Se agregó un correo de recuperación a la cuenta.");
        notifyUser(request.getRequesterUserId(), "Se agregó un correo de recuperación a tu cuenta.");
        return new RequestResult(request.getId(), "VERIFIED");
    }

    private void synchronizeEmailOwner(RecoveryEmailRequest request) {
        Usuario owner = users.findByCorreoIgnoreCase(request.getRecoveryEmail()).orElse(null);
        if (owner != null && request.getRequesterUserId().equals(owner.getId())) {
            request.setConsentRequired(false);
            request.setConsentApproved(false);
            request.setConsentRejected(true);
            request.setVerificationCodeHash(null);
            request.setVerificationExpiresAt(null);
            return;
        }
        if (owner == null) {
            boolean consentWasRequired = request.isConsentRequired();
            request.setConsentRequired(false);
            request.setRecipientUserId(null);
            request.setConsentApproved(true);
            if (consentWasRequired && !request.isEmailVerified()) {
                request.setVerificationCodeHash(null);
                request.setVerificationExpiresAt(null);
                Instant now = Instant.now();
                if (resendAllowed(request, now)) {
                    users.findById(request.getRequesterUserId())
                            .ifPresent(requester -> issueVerification(request, requester, now));
                }
            }
            return;
        }
        if (!request.isConsentRequired() || !owner.getId().equals(request.getRecipientUserId())) {
            request.setConsentRequired(true);
            request.setRecipientUserId(owner.getId());
            request.setConsentApproved(false);
            request.setEmailVerified(false);
            request.setVerificationCodeHash(null);
            request.setVerificationExpiresAt(null);
            request.setVerificationAttempts(0);
            Usuario requester = users.findById(request.getRequesterUserId()).orElse(null);
            Instant now = Instant.now();
            if (requester != null && resendAllowed(request, now)) {
                sendConsentRequest(request, requester, now);
            }
        }
    }

    private boolean createClaim(RecoveryEmailRequest request) {
        RecoveryEmailClaim byEmail = claims.findById(request.getRecoveryEmail()).orElse(null);
        if (byEmail != null) return request.getRequesterUserId().equals(byEmail.getUsuarioId());
        if (claims.findByUsuarioId(request.getRequesterUserId()).isPresent()) return false;
        Usuario currentOwner = users.findByCorreoIgnoreCase(request.getRecoveryEmail()).orElse(null);
        if (currentOwner != null && (request.getRequesterUserId().equals(currentOwner.getId())
                || !request.isConsentRequired() || !request.isConsentApproved()
                || !currentOwner.getId().equals(request.getRecipientUserId()))) {
            return false;
        }
        RecoveryEmailClaim claim = new RecoveryEmailClaim();
        claim.setEmail(request.getRecoveryEmail());
        claim.setUsuarioId(request.getRequesterUserId());
        claim.setLinkedAt(Instant.now());
        try {
            claims.insert(claim);
            return true;
        } catch (DuplicateKeyException exception) {
            return claims.findById(request.getRecoveryEmail())
                    .map(existing -> request.getRequesterUserId().equals(existing.getUsuarioId()))
                    .orElse(false);
        }
    }

    private void issueVerification(RecoveryEmailRequest request, Usuario requester, Instant now) {
        String code = generateCode();
        request.setVerificationCodeHash(passwordEncoder.encode(code));
        request.setVerificationExpiresAt(now.plus(Duration.ofMinutes(VERIFICATION_MINUTES)));
        request.setVerificationAttempts(0);
        request.setLastCodeSentAt(now);
        try {
            if (request.isConsentRequired()) {
                sendConsentEmail(request, requester, code);
            } else {
                emailService.enviarCodigoCorreoRecuperacion(
                        request.getRecoveryEmail(), request.getRequesterName(), code);
            }
        } catch (MailDeliveryException exception) {
            request.setVerificationCodeHash(null);
            request.setVerificationExpiresAt(null);
            request.setLastCodeSentAt(null);
            requests.save(request);
            throw exception;
        }
    }

    private void sendConsentRequest(RecoveryEmailRequest request, Usuario requester, Instant now) {
        if (request.getRecipientUserId() == null) return;
        Usuario recipient = users.findById(request.getRecipientUserId()).orElse(null);
        if (recipient == null) return;
        String code = generateCode();
        request.setVerificationCodeHash(passwordEncoder.encode(code));
        request.setVerificationExpiresAt(now.plus(Duration.ofMinutes(VERIFICATION_MINUTES)));
        request.setVerificationAttempts(0);
        sendConsentEmail(request, requester, code);
        request.setLastCodeSentAt(now);
        requests.save(request);
    }

    private void sendConsentEmail(RecoveryEmailRequest request, Usuario requester, String code) {
        emailService.enviarSolicitudCorreoRecuperacion(
                request.getRecoveryEmail(), displayName(users.findById(request.getRecipientUserId()).orElse(null)),
                request.getRequesterName(), code);
    }

    private boolean resendAllowed(RecoveryEmailRequest request, Instant now) {
        return request.getLastCodeSentAt() == null
                || !request.getLastCodeSentAt().plusSeconds(RESEND_SECONDS).isAfter(now);
    }

    private RequestResult summaryResult(RecoveryEmailRequest request) {
        return new RequestResult(request.getId(), summary(request).status());
    }

    private RequestSummary summary(RecoveryEmailRequest request) {
        String status;
        if (request.isConsentRejected()) status = "REJECTED";
        else if (!request.getRequestExpiresAt().isAfter(Instant.now())) status = "EXPIRED";
        else if (request.isConsentRequired() && !request.isConsentApproved()) {
            status = "PENDING_CONSENT";
        } else if (request.isEmailVerified()) status = "VERIFIED";
        else if (request.getVerificationExpiresAt() == null
                || !request.getVerificationExpiresAt().isAfter(Instant.now())) status = "CODE_EXPIRED";
        else status = "PENDING_VERIFICATION";
        return new RequestSummary(request.getId(), request.getRecoveryEmail(), status, request.getCreatedAt());
    }

    private void notifyUser(String userId, String action) {
        users.findById(userId).ifPresent(user -> alerts.notify(user.getCorreo(), action));
    }

    private static String displayName(Usuario user) {
        return user == null || !StringUtils.hasText(user.getNombre()) ? "usuario Digitrans" : user.getNombre().trim();
    }

    private static String normalize(String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    }

    private static boolean validEmail(String email) {
        return email.length() <= 254 && email.matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$");
    }

    private static String generateCode() {
        return String.format("%06d", RANDOM.nextInt(1_000_000));
    }

    public record Overview(String recoveryEmail, RequestSummary ownRequest, List<ConsentSummary> consentRequests) { }
    public record RequestSummary(String id, String recoveryEmail, String status, Instant createdAt) { }
    public record ConsentSummary(String id, String requesterName, String recoveryEmail, Instant createdAt) { }
    public record RequestResult(String requestId, String status) { }
    public record AccountRecoveryResult(String email, String name) { }
}
