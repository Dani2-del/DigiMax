package com.Servicio.Acceso.web;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import com.Servicio.Acceso.model.Usuario;
import com.Servicio.Acceso.security.AuthenticatedUserPrincipal;
import com.Servicio.Acceso.security.JwtAuthenticationFilter;
import com.Servicio.Acceso.security.JwtService;
import com.Servicio.Acceso.service.AccountService;
import com.Servicio.Acceso.service.UserSessionService;
import com.Servicio.Acceso.service.SecurityActivityService;
import com.Servicio.Acceso.repository.UsuarioRepository;
import com.Servicio.Acceso.service.TotpService;
import com.Servicio.Acceso.service.SecurityAlertService;
import com.Servicio.Acceso.service.MailDeliveryException;
import com.Servicio.Acceso.service.RecoveryEmailService;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.servlet.http.HttpServletRequest;

@RestController
@RequestMapping("/api/internal/account-security")
public class AccountSecurityApiController {

    public static final String SERVICE_KEY_HEADER = "X-Account-Security-Key";

    private final AccountService accounts;
    private final UserSessionService sessions;
    private final UserDetailsService userDetailsService;
    private final JwtService jwtService;
    private final com.Servicio.Acceso.service.AccountService accountService;
    private final SecurityActivityService activity;
    private final UsuarioRepository users;
    private final TotpService totp;
    private final SecurityAlertService alerts;
    private final RecoveryEmailService recoveryEmails;
    private final byte[] serviceKey;

    public AccountSecurityApiController(AccountService accounts, UserSessionService sessions,
            UserDetailsService userDetailsService, JwtService jwtService,
            com.Servicio.Acceso.service.AccountService accountService,
            SecurityActivityService activity, UsuarioRepository users,
            TotpService totp,
            SecurityAlertService alerts,
            RecoveryEmailService recoveryEmails,
            @Value("${app.internal.account-security-api-key}") String serviceKey) {
        if (!StringUtils.hasText(serviceKey)) {
            throw new IllegalArgumentException("ACCOUNT_SECURITY_API_KEY debe tener un valor.");
        }
        this.accounts = accounts;
        this.sessions = sessions;
        this.userDetailsService = userDetailsService;
        this.jwtService = jwtService;
        this.accountService = accountService;
        this.activity = activity;
        this.users = users;
        this.totp = totp;
        this.alerts = alerts;
        this.recoveryEmails = recoveryEmails;
        this.serviceKey = serviceKey.getBytes(StandardCharsets.UTF_8);
    }

    @PostMapping("/recovery/request")
    public RecoveryResponse requestRecovery(
            @RequestHeader(name = SERVICE_KEY_HEADER, required = false) String suppliedKey,
            @Valid @RequestBody RecoveryRequest request) {
        requireServiceKey(suppliedKey);
        try {
            accountService.requestPasswordRecovery(request.email());
            return new RecoveryResponse(true, "ACCEPTED");
        } catch (MailDeliveryException exception) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "No se pudo procesar la solicitud de recuperación.");
        }
    }

    @PostMapping("/recovery/verify")
    public RecoveryResponse verifyRecovery(
            @RequestHeader(name = SERVICE_KEY_HEADER, required = false) String suppliedKey,
            @Valid @RequestBody RecoveryVerifyRequest request) {
        requireServiceKey(suppliedKey);
        boolean valid = accountService.verifyRecoveryCode(request.email(), request.code());
        return new RecoveryResponse(valid, valid ? "VERIFIED" : "INVALID");
    }

    @PostMapping("/recovery/reset")
    public RecoveryResponse resetRecovery(
            @RequestHeader(name = SERVICE_KEY_HEADER, required = false) String suppliedKey,
            @Valid @RequestBody RecoveryResetRequest request) {
        requireServiceKey(suppliedKey);
        boolean changed = accountService.resetPassword(request.email(), request.code(), request.newPassword());
        if (changed) {
            sessions.revokeAllExceptEmail(request.email(), null);
            activity.record(request.email(), "PASSWORD_RECOVERED", "Contraseña restablecida y sesiones cerradas.");
            alerts.notify(request.email(), "Se restableció la contraseña y se cerraron las sesiones.");
        }
        return new RecoveryResponse(changed, changed ? "CHANGED" : "INVALID");
    }

    @PostMapping("/recovery/account/request")
    public RecoveryResponse requestAccountRecovery(
            @RequestHeader(name = SERVICE_KEY_HEADER, required = false) String suppliedKey,
            @Valid @RequestBody RecoveryRequest request) {
        requireServiceKey(suppliedKey);
        try {
            recoveryEmails.requestAccountRecovery(request.email());
            return new RecoveryResponse(true, "ACCEPTED");
        } catch (MailDeliveryException exception) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "No se pudo procesar la solicitud de recuperación.");
        }
    }

    @PostMapping("/recovery/account/verify")
    public AccountRecoveryResponse verifyAccountRecovery(
            @RequestHeader(name = SERVICE_KEY_HEADER, required = false) String suppliedKey,
            @Valid @RequestBody RecoveryVerifyRequest request) {
        requireServiceKey(suppliedKey);
        var result = recoveryEmails.verifyAccountRecovery(request.email(), request.code());
        return result.map(account -> new AccountRecoveryResponse(true, "VERIFIED", account.email(), account.name()))
                .orElseGet(() -> new AccountRecoveryResponse(false, "INVALID", null, null));
    }

    @PostMapping("/recovery/account/reset")
    public AccountRecoveryResponse resetAccountByRecoveryEmail(
            @RequestHeader(name = SERVICE_KEY_HEADER, required = false) String suppliedKey,
            @Valid @RequestBody RecoveryResetRequest request) {
        requireServiceKey(suppliedKey);
        var result = recoveryEmails.resetPasswordByRecoveryEmail(
                request.email(), request.code(), request.newPassword());
        if (result.isEmpty()) {
            return new AccountRecoveryResponse(false, "INVALID", null, null);
        }
        var account = result.get();
        sessions.revokeAllExceptEmail(account.email(), null);
        activity.record(account.email(), "PASSWORD_RECOVERED", "Contraseña restablecida con correo de recuperación.");
        alerts.notify(account.email(), "Se restableció la contraseña y se cerraron las sesiones.");
        return new AccountRecoveryResponse(true, "CHANGED", account.email(), account.name());
    }

    @GetMapping("/recovery-email")
    public RecoveryEmailOverviewResponse recoveryEmailOverview(
            @AuthenticationPrincipal AuthenticatedUserPrincipal principal,
            @RequestHeader(name = SERVICE_KEY_HEADER, required = false) String suppliedKey) {
        requireServiceKey(suppliedKey);
        var overview = recoveryEmails.overview(principal.id());
        return new RecoveryEmailOverviewResponse(
                overview.recoveryEmail(), overview.ownRequest(), overview.consentRequests());
    }

    @PostMapping("/recovery-email/request")
    public RecoveryEmailActionResponse requestRecoveryEmail(
            @AuthenticationPrincipal AuthenticatedUserPrincipal principal,
            @RequestAttribute(name = JwtAuthenticationFilter.SESSION_ID_ATTRIBUTE, required = false)
                    String currentSessionId,
            @RequestHeader(name = SERVICE_KEY_HEADER, required = false) String suppliedKey,
            @Valid @RequestBody RecoveryEmailSetupRequest request) {
        requireServiceKey(suppliedKey);
        requireCurrentSession(currentSessionId);
        var result = recoveryEmails.request(principal.id(), request.email());
        return new RecoveryEmailActionResponse(result.requestId(), result.status());
    }

    @PostMapping("/recovery-email/verify")
    public RecoveryEmailActionResponse verifyRecoveryEmail(
            @AuthenticationPrincipal AuthenticatedUserPrincipal principal,
            @RequestAttribute(name = JwtAuthenticationFilter.SESSION_ID_ATTRIBUTE, required = false)
                    String currentSessionId,
            @RequestHeader(name = SERVICE_KEY_HEADER, required = false) String suppliedKey,
            @Valid @RequestBody RecoveryEmailVerifyRequest request) {
        requireServiceKey(suppliedKey);
        requireCurrentSession(currentSessionId);
        var result = recoveryEmails.verify(principal.id(), request.requestId(), request.code());
        return new RecoveryEmailActionResponse(result.requestId(), result.status());
    }

    @PostMapping("/recovery-email/consent")
    public RecoveryEmailActionResponse decideRecoveryEmailConsent(
            @AuthenticationPrincipal AuthenticatedUserPrincipal principal,
            @RequestAttribute(name = JwtAuthenticationFilter.SESSION_ID_ATTRIBUTE, required = false)
                    String currentSessionId,
            @RequestHeader(name = SERVICE_KEY_HEADER, required = false) String suppliedKey,
            @Valid @RequestBody RecoveryEmailConsentRequest request) {
        requireServiceKey(suppliedKey);
        requireCurrentSession(currentSessionId);
        var result = recoveryEmails.decide(
                principal.id(), request.requestId(), request.approved(), request.code());
        return new RecoveryEmailActionResponse(result.requestId(), result.status());
    }

    @GetMapping("/events")
    public java.util.List<ActivityResponse> securityEvents(
            @AuthenticationPrincipal AuthenticatedUserPrincipal principal,
            @RequestHeader(name = SERVICE_KEY_HEADER, required = false) String suppliedKey) {
        requireServiceKey(suppliedKey);
        return activity.recent(principal.id()).stream()
                .map(event -> new ActivityResponse(event.getTipo(), event.getDescripcion(), event.getOcurrioEn()))
                .toList();
    }

    @GetMapping("/events/history")
    public ActivityPageResponse securityEventHistory(
            @AuthenticationPrincipal AuthenticatedUserPrincipal principal,
            @RequestHeader(name = SERVICE_KEY_HEADER, required = false) String suppliedKey,
            @org.springframework.web.bind.annotation.RequestParam(defaultValue = "0") int page) {
        requireServiceKey(suppliedKey);
        var result = activity.page(principal.id(), page, 5);
        var entries = result.getContent().stream()
                .map(event -> new ActivityResponse(event.getTipo(), event.getDescripcion(), event.getOcurrioEn()))
                .toList();
        return new ActivityPageResponse(entries, result.getNumber(), result.getTotalPages(),
                result.getTotalElements());
    }

    @GetMapping("/mfa/status")
    public MfaStatusResponse mfaStatus(@AuthenticationPrincipal AuthenticatedUserPrincipal principal,
            @RequestHeader(name = SERVICE_KEY_HEADER, required = false) String suppliedKey) {
        requireServiceKey(suppliedKey);
        return new MfaStatusResponse(principal.mfaEnabled(), principal.mfaRecoveryCodesRemaining());
    }

    @PostMapping("/mfa/setup")
    public TotpService.Setup mfaSetup(@AuthenticationPrincipal AuthenticatedUserPrincipal principal,
            @RequestHeader(name = SERVICE_KEY_HEADER, required = false) String suppliedKey) {
        requireServiceKey(suppliedKey);
        requireVerifiedRecoveryEmail(principal);
        return totp.startSetup(principal.getUsername());
    }

    @PostMapping("/mfa/confirm")
    public MfaConfirmResponse mfaConfirm(@AuthenticationPrincipal AuthenticatedUserPrincipal principal,
            @RequestHeader(name = SERVICE_KEY_HEADER, required = false) String suppliedKey,
            @Valid @RequestBody MfaCodeRequest request) {
        requireServiceKey(suppliedKey);
        requireVerifiedRecoveryEmail(principal);
        java.util.List<String> codes = totp.confirmSetup(principal.getUsername(), request.code()).orElse(null);
        if (codes != null) {
            activity.record(principal.getUsername(), "MFA_ENABLED", "Autenticación en dos pasos activada.");
            alerts.notify(principal.getUsername(), "Se activó la verificación en dos pasos.");
        }
        return new MfaConfirmResponse(codes != null, codes == null ? java.util.List.of() : codes);
    }

    private void requireVerifiedRecoveryEmail(AuthenticatedUserPrincipal principal) {
        String recoveryEmail = principal == null ? null : recoveryEmails.overview(principal.id()).recoveryEmail();
        if (!StringUtils.hasText(recoveryEmail)) {
            throw new ResponseStatusException(HttpStatus.PRECONDITION_REQUIRED,
                    "Debes configurar y verificar un correo de recuperación antes de activar la verificación en dos pasos.");
        }
    }

    @PostMapping("/mfa/disable")
    public OperationResponse mfaDisable(@AuthenticationPrincipal UserDetails principal,
            @RequestHeader(name = SERVICE_KEY_HEADER, required = false) String suppliedKey,
            @Valid @RequestBody MfaCodeRequest request) {
        requireServiceKey(suppliedKey);
        boolean disabled = totp.disable(principal.getUsername(), request.code());
        if (disabled) {
            activity.record(principal.getUsername(), "MFA_DISABLED", "Autenticación en dos pasos desactivada.");
            alerts.notify(principal.getUsername(), "Se desactivó la verificación en dos pasos.");
        }
        return new OperationResponse(disabled, disabled ? "DISABLED" : "INVALID_CODE");
    }

    @PostMapping("/mfa/verify-login")
    public OperationResponse mfaVerifyLogin(
            @RequestHeader(name = SERVICE_KEY_HEADER, required = false) String suppliedKey,
            @Valid @RequestBody MfaLoginRequest request) {
        requireServiceKey(suppliedKey);
        return new OperationResponse(totp.verifyLoginCode(request.email(), request.code()), "VERIFIED");
    }

    @PostMapping("/password/validate")
    public PasswordValidationResponse validatePasswordChange(
            @AuthenticationPrincipal UserDetails principal,
            @RequestHeader(name = SERVICE_KEY_HEADER, required = false) String suppliedKey,
            @Valid @RequestBody PasswordValidationRequest request) {
        requireServiceKey(suppliedKey);
        AccountService.PasswordChangeValidation result = accounts.validatePasswordChange(
                principal.getUsername(), request.currentPassword(), request.newPassword());
        return new PasswordValidationResponse(result.name());
    }

    @PostMapping("/password/change")
    public OperationResponse changePassword(
            @AuthenticationPrincipal UserDetails principal,
            @RequestAttribute(name = JwtAuthenticationFilter.SESSION_ID_ATTRIBUTE, required = false)
                    String currentSessionId,
            @RequestHeader(name = SERVICE_KEY_HEADER, required = false) String suppliedKey,
            @Valid @RequestBody PasswordChangeRequest request) {
        requireServiceKey(suppliedKey);
        requireCurrentSession(currentSessionId);
        if (!accounts.changePasswordHash(principal.getUsername(), request.passwordHash())) {
            return new OperationResponse(false, "INVALID_PASSWORD");
        }
        activity.record(principal.getUsername(), "PASSWORD_CHANGED", "Contraseña actualizada.");
        alerts.notify(principal.getUsername(), "Se cambió la contraseña.");
        sessions.revokeAllExceptEmail(principal.getUsername(), currentSessionId);
        return new OperationResponse(true, "CHANGED");
    }

    @PostMapping("/email/availability")
    public EmailAvailabilityResponse emailAvailability(
            @AuthenticationPrincipal UserDetails principal,
            @RequestHeader(name = SERVICE_KEY_HEADER, required = false) String suppliedKey,
            @Valid @RequestBody EmailChangeRequest request) {
        requireServiceKey(suppliedKey);
        AccountService.ProfileUpdateResult result = accounts.validateEmailChange(
                principal.getUsername(), request.email());
        return new EmailAvailabilityResponse(result.name());
    }

    @PostMapping("/email/change")
    public EmailChangeResponse changeEmail(
            @AuthenticationPrincipal UserDetails principal,
            @RequestAttribute(name = JwtAuthenticationFilter.SESSION_ID_ATTRIBUTE, required = false)
                    String currentSessionId,
            @RequestHeader(name = SERVICE_KEY_HEADER, required = false) String suppliedKey,
            @Valid @RequestBody EmailChangeRequest request,
            HttpServletRequest servletRequest) {
        requireServiceKey(suppliedKey);
        requireCurrentSession(currentSessionId);

        final Usuario updated;
        try {
            updated = accounts.changeEmail(principal.getUsername(), request.email())
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT,
                            "No se pudo actualizar el correo de la cuenta."));
        } catch (DuplicateKeyException exception) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Ese correo ya está asociado a otra cuenta.");
        }
        activity.record(updated.getCorreo(), "EMAIL_CHANGED", "Correo principal actualizado.");
        alerts.notify(principal.getUsername(), "Se cambió el correo principal de la cuenta.");
        alerts.notify(updated.getCorreo(), "Se cambió el correo principal de la cuenta.");

        UserDetails updatedPrincipal = userDetailsService.loadUserByUsername(updated.getCorreo());
        String token = sessions.rotateSessionToken(updatedPrincipal, servletRequest);
        long expiresAt = jwtService.extractExpiration(token).getTime() / 1000;
        return new EmailChangeResponse(updated.getCorreo(), updated.getNombre(), token, expiresAt);
    }

    private void requireServiceKey(String suppliedKey) {
        if (suppliedKey == null || !MessageDigest.isEqual(
                serviceKey, suppliedKey.getBytes(StandardCharsets.UTF_8))) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Credencial de servicio inválida.");
        }
    }

    private static void requireCurrentSession(String sessionId) {
        if (!StringUtils.hasText(sessionId)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,
                    "Se requiere una sesión web activa.");
        }
    }

    public record PasswordValidationRequest(@NotBlank String currentPassword, @NotBlank String newPassword) { }
    public record PasswordChangeRequest(@NotBlank String passwordHash) { }
    public record EmailChangeRequest(@NotBlank @Email String email) { }
    public record PasswordValidationResponse(String status) { }
    public record EmailAvailabilityResponse(String status) { }
    public record OperationResponse(boolean success, String status) { }
    public record EmailChangeResponse(String email, String name, String token, long expiresAtEpochSeconds) { }
    public record RecoveryRequest(@NotBlank @Email String email) { }
    public record RecoveryVerifyRequest(@NotBlank @Email String email, @NotBlank String code) { }
    public record RecoveryResetRequest(@NotBlank @Email String email, @NotBlank String code,
            @NotBlank String newPassword) { }
    public record RecoveryResponse(boolean success, String status) { }
    public record AccountRecoveryResponse(boolean success, String status, String email, String name) { }
    public record RecoveryEmailOverviewResponse(String recoveryEmail,
            RecoveryEmailService.RequestSummary ownRequest,
            java.util.List<RecoveryEmailService.ConsentSummary> consentRequests) { }
    public record RecoveryEmailActionResponse(String requestId, String status) { }
    public record RecoveryEmailSetupRequest(@NotBlank @Email String email) { }
    public record RecoveryEmailVerifyRequest(@NotBlank String requestId, @NotBlank String code) { }
    public record RecoveryEmailConsentRequest(@NotBlank String requestId, boolean approved, String code) { }
    public record ActivityResponse(String type, String description, java.time.Instant occurredAt) { }
    public record ActivityPageResponse(java.util.List<ActivityResponse> events, int page,
            int totalPages, long totalEvents) { }
    public record MfaCodeRequest(@NotBlank String code) { }
    public record MfaLoginRequest(@NotBlank @Email String email, @NotBlank String code) { }
    public record MfaStatusResponse(boolean enabled, int recoveryCodesRemaining) { }
    public record MfaConfirmResponse(boolean enabled, java.util.List<String> recoveryCodes) { }
}
