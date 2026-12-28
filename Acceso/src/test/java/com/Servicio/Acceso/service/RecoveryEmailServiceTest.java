package com.Servicio.Acceso.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

import com.Servicio.Acceso.model.AccountRecoveryChallenge;
import com.Servicio.Acceso.model.RecoveryEmailClaim;
import com.Servicio.Acceso.model.RecoveryEmailRequest;
import com.Servicio.Acceso.model.Usuario;
import com.Servicio.Acceso.repository.AccountRecoveryChallengeRepository;
import com.Servicio.Acceso.repository.RecoveryEmailClaimRepository;
import com.Servicio.Acceso.repository.RecoveryEmailRequestRepository;
import com.Servicio.Acceso.repository.UsuarioRepository;

@ExtendWith(MockitoExtension.class)
class RecoveryEmailServiceTest {

    @Mock
    private UsuarioRepository users;
    @Mock
    private RecoveryEmailClaimRepository claims;
    @Mock
    private RecoveryEmailRequestRepository requests;
    @Mock
    private AccountRecoveryChallengeRepository challenges;
    @Mock
    private PasswordEncoder passwordEncoder;
    @Mock
    private EmailService emailService;
    @Mock
    private SecurityActivityService activity;
    @Mock
    private SecurityAlertService alerts;

    private RecoveryEmailService service;

    @BeforeEach
    void setUp() {
        service = new RecoveryEmailService(users, claims, requests, challenges, passwordEncoder,
                emailService, activity, alerts);
    }

    @Test
    void doesNotClaimAnEmailThatBecameTheRequestersPrimaryAddress() {
        RecoveryEmailRequest request = pendingRequest();
        Usuario requester = user("requester", "recovery@example.com");
        when(requests.findById("request-1")).thenReturn(Optional.of(request));
        when(passwordEncoder.matches("123456", "hashed-code")).thenReturn(true);
        when(users.findByCorreoIgnoreCase("recovery@example.com")).thenReturn(Optional.of(requester));

        RecoveryEmailService.RequestResult result = service.verify("requester", "request-1", "123456");

        assertThat(result.status()).isEqualTo("EMAIL_UNAVAILABLE");
        assertThat(request.isConsentRejected()).isTrue();
        verify(requests, atLeastOnce()).save(request);
        verify(claims, never()).insert(any(RecoveryEmailClaim.class));
    }

    @Test
    void requiresConsentIfAnUnclaimedEmailBecomesAnotherUsersPrimaryAddress() {
        RecoveryEmailRequest request = pendingRequest();
        Usuario owner = user("owner", "recovery@example.com");
        when(requests.findById("request-1")).thenReturn(Optional.of(request));
        when(passwordEncoder.matches("123456", "hashed-code")).thenReturn(true);
        when(users.findByCorreoIgnoreCase("recovery@example.com")).thenReturn(Optional.of(owner));
        when(users.findById("requester")).thenReturn(Optional.of(user("requester", "person@example.com")));
        when(users.findById("owner")).thenReturn(Optional.of(owner));

        RecoveryEmailService.RequestResult result = service.verify("requester", "request-1", "123456");

        assertThat(result.status()).isEqualTo("PENDING_CONSENT");
        assertThat(request.getRecipientUserId()).isEqualTo("owner");
        assertThat(request.isConsentRequired()).isTrue();
        assertThat(request.isEmailVerified()).isFalse();
        verify(claims, never()).insert(any(RecoveryEmailClaim.class));
    }

    @Test
    void onlyTheCurrentEmailOwnerCanApproveAndClaimTheRecoveryAddress() {
        Usuario requester = user("requester", "person@example.com");
        Usuario owner = user("owner", "recovery@example.com");
        when(users.findById("requester")).thenReturn(Optional.of(requester));
        when(users.findById("owner")).thenReturn(Optional.of(owner));
        when(users.findByCorreoIgnoreCase("recovery@example.com")).thenReturn(Optional.of(owner));
        when(passwordEncoder.encode(any(CharSequence.class))).thenAnswer(invocation ->
                "hashed:" + invocation.<CharSequence>getArgument(0));

        RecoveryEmailService.RequestResult requested = service.request("requester", "recovery@example.com");

        ArgumentCaptor<String> code = ArgumentCaptor.forClass(String.class);
        verify(emailService).enviarSolicitudCorreoRecuperacion(
                eq("recovery@example.com"), eq("Test User"), eq("Test User"), code.capture());
        ArgumentCaptor<RecoveryEmailRequest> savedRequest = ArgumentCaptor.forClass(RecoveryEmailRequest.class);
        verify(requests, atLeastOnce()).save(savedRequest.capture());
        when(requests.findById(requested.requestId())).thenReturn(Optional.of(savedRequest.getValue()));
        when(passwordEncoder.matches(code.getValue(), "hashed:" + code.getValue())).thenReturn(true);

        RecoveryEmailService.RequestResult unauthorized =
                service.decide("another-user", requested.requestId(), true, code.getValue());
        RecoveryEmailService.RequestResult approved =
                service.decide("owner", requested.requestId(), true, code.getValue());

        assertThat(unauthorized.status()).isEqualTo("EXPIRED");
        assertThat(approved.status()).isEqualTo("VERIFIED");
        ArgumentCaptor<RecoveryEmailClaim> claim = ArgumentCaptor.forClass(RecoveryEmailClaim.class);
        verify(claims).insert(claim.capture());
        assertThat(claim.getValue().getUsuarioId()).isEqualTo("requester");
        assertThat(claim.getValue().getEmail()).isEqualTo("recovery@example.com");
    }

    @Test
    void sendsARegularVerificationCodeIfThePendingEmailBecomesUnclaimed() {
        RecoveryEmailRequest request = pendingRequest();
        request.setConsentRequired(true);
        request.setConsentApproved(false);
        request.setRecipientUserId("former-owner");
        request.setLastCodeSentAt(Instant.now().minusSeconds(120));
        Usuario requester = user("requester", "person@example.com");
        when(claims.findByUsuarioId("requester")).thenReturn(Optional.empty());
        when(users.findById("requester")).thenReturn(Optional.of(requester));
        when(users.findByCorreoIgnoreCase("recovery@example.com")).thenReturn(Optional.empty());
        when(requests.findFirstByRequesterUserIdAndRequestExpiresAtAfterOrderByCreatedAtDesc(
                org.mockito.ArgumentMatchers.eq("requester"), any(Instant.class)))
                .thenReturn(Optional.of(request));
        when(passwordEncoder.encode(any(CharSequence.class))).thenReturn("hashed-new-code");

        RecoveryEmailService.RequestResult result = service.request("requester", "recovery@example.com");

        assertThat(result.status()).isEqualTo("PENDING_VERIFICATION");
        assertThat(request.isConsentRequired()).isFalse();
        assertThat(request.isConsentApproved()).isTrue();
        assertThat(request.getRecipientUserId()).isNull();
        verify(emailService).enviarCodigoCorreoRecuperacion(
                eq("recovery@example.com"), eq("Test User"),
                org.mockito.ArgumentMatchers.matches("\\d{6}"));
    }

    @Test
    void resetsThePrimaryAccountPasswordAfterValidatingItsRecoveryEmailCode() {
        RecoveryEmailClaim claim = new RecoveryEmailClaim();
        claim.setEmail("recovery@example.com");
        claim.setUsuarioId("account");
        AccountRecoveryChallenge challenge = new AccountRecoveryChallenge();
        challenge.setRecoveryEmail("recovery@example.com");
        challenge.setUserId("account");
        challenge.setCodeHash("hashed-code");
        challenge.setExpiresAt(Instant.now().plusSeconds(300));
        Usuario account = user("account", "primary@example.com");
        account.setActivo(true);
        account.setVerificado(true);
        when(claims.findById("recovery@example.com")).thenReturn(Optional.of(claim));
        when(challenges.findById("recovery@example.com")).thenReturn(Optional.of(challenge));
        when(passwordEncoder.matches("123456", "hashed-code")).thenReturn(true);
        when(passwordEncoder.encode(any(CharSequence.class))).thenReturn("new-hash");
        when(users.findById("account")).thenReturn(Optional.of(account));

        Optional<RecoveryEmailService.AccountRecoveryResult> result =
                service.resetPasswordByRecoveryEmail(
                        "recovery@example.com", "123456", "new-password");

        assertThat(result).contains(new RecoveryEmailService.AccountRecoveryResult(
                "primary@example.com", "Test User"));
        assertThat(account.getPasswordHash()).isEqualTo("new-hash");
        verify(users).save(account);
        verify(challenges).delete(challenge);
    }

    private static RecoveryEmailRequest pendingRequest() {
        RecoveryEmailRequest request = new RecoveryEmailRequest();
        request.setId("request-1");
        request.setRequesterUserId("requester");
        request.setRequesterName("Test User");
        request.setRecoveryEmail("recovery@example.com");
        request.setRequestExpiresAt(Instant.now().plusSeconds(3600));
        request.setVerificationExpiresAt(Instant.now().plusSeconds(300));
        request.setVerificationCodeHash("hashed-code");
        request.setConsentApproved(true);
        return request;
    }

    private static Usuario user(String id, String email) {
        Usuario user = new Usuario(email, "password-hash", "Test User");
        user.setId(id);
        return user;
    }
}
