package com.seguridad.seguridad.service;

import java.time.Duration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

@Service
public class AccountSecurityClient {

    private final RestClient client;
    private final String serviceKey;

    public AccountSecurityClient(
            @Value("${app.acceso.internal-url}") String accessUrl,
            @Value("${app.account.security-api-key}") String serviceKey) {
        if (serviceKey == null || serviceKey.isBlank()) {
            throw new IllegalArgumentException("ACCOUNT_SECURITY_API_KEY debe tener un valor.");
        }
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(3));
        factory.setReadTimeout(Duration.ofSeconds(5));
        this.client = RestClient.builder().baseUrl(accessUrl).requestFactory(factory)
                .requestInterceptor(new CorrelatedAccessRequestInterceptor()).build();
        this.serviceKey = serviceKey;
    }

    public StatusResponse validatePassword(String token, String currentPassword, String newPassword) {
        return client.post().uri("/api/internal/account-security/password/validate")
                .headers(headers -> addHeaders(headers, token))
                .body(new PasswordValidationRequest(currentPassword, newPassword))
                .retrieve().body(StatusResponse.class);
    }

    public OperationResponse changePassword(String token, String passwordHash) {
        return client.post().uri("/api/internal/account-security/password/change")
                .headers(headers -> addHeaders(headers, token))
                .body(new PasswordChangeRequest(passwordHash))
                .retrieve().body(OperationResponse.class);
    }

    public StatusResponse checkEmailAvailability(String token, String email) {
        return client.post().uri("/api/internal/account-security/email/availability")
                .headers(headers -> addHeaders(headers, token))
                .body(new EmailChangeRequest(email))
                .retrieve().body(StatusResponse.class);
    }

    public EmailChangeResponse changeEmail(String token, String email) {
        return client.post().uri("/api/internal/account-security/email/change")
                .headers(headers -> addHeaders(headers, token))
                .body(new EmailChangeRequest(email))
                .retrieve().body(EmailChangeResponse.class);
    }

    public RecoveryResponse requestRecovery(String email) {
        return client.post().uri("/api/internal/account-security/recovery/request")
                .header("X-Account-Security-Key", serviceKey)
                .body(new RecoveryRequest(email))
                .retrieve().body(RecoveryResponse.class);
    }

    public RecoveryResponse verifyRecovery(String email, String code) {
        return client.post().uri("/api/internal/account-security/recovery/verify")
                .header("X-Account-Security-Key", serviceKey)
                .body(new RecoveryVerifyRequest(email, code))
                .retrieve().body(RecoveryResponse.class);
    }

    public RecoveryResponse resetRecovery(String email, String code, String newPassword) {
        return client.post().uri("/api/internal/account-security/recovery/reset")
                .header("X-Account-Security-Key", serviceKey)
                .body(new RecoveryResetRequest(email, code, newPassword))
                .retrieve().body(RecoveryResponse.class);
    }

    public RecoveryResponse requestAccountRecovery(String recoveryEmail) {
        return client.post().uri("/api/internal/account-security/recovery/account/request")
                .header("X-Account-Security-Key", serviceKey)
                .body(new RecoveryRequest(recoveryEmail))
                .retrieve().body(RecoveryResponse.class);
    }

    public AccountRecoveryResponse verifyAccountRecovery(String recoveryEmail, String code) {
        return client.post().uri("/api/internal/account-security/recovery/account/verify")
                .header("X-Account-Security-Key", serviceKey)
                .body(new RecoveryVerifyRequest(recoveryEmail, code))
                .retrieve().body(AccountRecoveryResponse.class);
    }

    public AccountRecoveryResponse resetAccountRecovery(
            String recoveryEmail, String code, String newPassword) {
        return client.post().uri("/api/internal/account-security/recovery/account/reset")
                .header("X-Account-Security-Key", serviceKey)
                .body(new RecoveryResetRequest(recoveryEmail, code, newPassword))
                .retrieve().body(AccountRecoveryResponse.class);
    }

    public RecoveryEmailOverview recoveryEmailOverview(String token) {
        return client.get().uri("/api/internal/account-security/recovery-email")
                .headers(headers -> addHeaders(headers, token))
                .retrieve().body(RecoveryEmailOverview.class);
    }

    public RecoveryEmailAction requestRecoveryEmail(String token, String email) {
        return client.post().uri("/api/internal/account-security/recovery-email/request")
                .headers(headers -> addHeaders(headers, token))
                .body(new RecoveryEmailSetupRequest(email))
                .retrieve().body(RecoveryEmailAction.class);
    }

    public RecoveryEmailAction verifyRecoveryEmail(String token, String requestId, String code) {
        return client.post().uri("/api/internal/account-security/recovery-email/verify")
                .headers(headers -> addHeaders(headers, token))
                .body(new RecoveryEmailVerifyRequest(requestId, code))
                .retrieve().body(RecoveryEmailAction.class);
    }

    public RecoveryEmailAction decideRecoveryEmailConsent(
            String token, String requestId, boolean approved, String code) {
        return client.post().uri("/api/internal/account-security/recovery-email/consent")
                .headers(headers -> addHeaders(headers, token))
                .body(new RecoveryEmailConsentRequest(requestId, approved, code))
                .retrieve().body(RecoveryEmailAction.class);
    }

    public java.util.List<ActivityEvent> securityEvents(String token) {
        return client.get().uri("/api/internal/account-security/events")
                .headers(headers -> addHeaders(headers, token))
                .retrieve().body(new org.springframework.core.ParameterizedTypeReference<java.util.List<ActivityEvent>>() { });
    }

    public ActivityPage securityEventHistory(String token, int page) {
        return client.get().uri(uriBuilder -> uriBuilder
                        .path("/api/internal/account-security/events/history")
                        .queryParam("page", Math.max(0, page))
                        .build())
                .headers(headers -> addHeaders(headers, token))
                .retrieve().body(ActivityPage.class);
    }

    public MfaStatus mfaStatus(String token) {
        return client.get().uri("/api/internal/account-security/mfa/status")
                .headers(headers -> addHeaders(headers, token)).retrieve().body(MfaStatus.class);
    }

    public MfaSetup startMfaSetup(String token) {
        return client.post().uri("/api/internal/account-security/mfa/setup")
                .headers(headers -> addHeaders(headers, token)).retrieve().body(MfaSetup.class);
    }

    public MfaConfirm confirmMfa(String token, String code) {
        return client.post().uri("/api/internal/account-security/mfa/confirm")
                .headers(headers -> addHeaders(headers, token)).body(new CodeRequest(code))
                .retrieve().body(MfaConfirm.class);
    }

    public OperationResponse disableMfa(String token, String code) {
        return client.post().uri("/api/internal/account-security/mfa/disable")
                .headers(headers -> addHeaders(headers, token)).body(new CodeRequest(code))
                .retrieve().body(OperationResponse.class);
    }

    public TransactionReport createTransactionReport(
            String token, String service, String operationId, String reason, String details, String imagenData) {
        return client.post().uri("/api/internal/account-security/transaction-reports")
                .headers(headers -> addHeaders(headers, token))
                .body(new TransactionReportRequest(service, operationId, reason, details, imagenData))
                .retrieve().body(TransactionReport.class);
    }

    public java.util.List<TransactionReport> myTransactionReports(String token) {
        java.util.List<TransactionReport> result = client.get()
                .uri("/api/internal/account-security/transaction-reports")
                .headers(headers -> addHeaders(headers, token))
                .retrieve().body(new org.springframework.core.ParameterizedTypeReference<>() { });
        return result == null ? java.util.List.of() : result;
    }

    public java.util.List<TransactionReport> transactionReportQueue(String token) {
        java.util.List<TransactionReport> result = client.get()
                .uri("/api/internal/account-security/transaction-reports/admin")
                .headers(headers -> addHeaders(headers, token))
                .retrieve().body(new org.springframework.core.ParameterizedTypeReference<>() { });
        return result == null ? java.util.List.of() : result;
    }

    public TransactionReport updateTransactionReport(String token, String id, String status, String note) {
        return client.patch().uri("/api/internal/account-security/transaction-reports/admin")
                .headers(headers -> addHeaders(headers, token))
                .body(new UpdateTransactionReportRequest(id, status, note))
                .retrieve().body(TransactionReport.class);
    }

    private void addHeaders(HttpHeaders headers, String token) {
        if (token == null || token.isBlank()) {
            throw new IllegalStateException("No se encontró una sesión autenticada.");
        }
        headers.setBearerAuth(token);
        headers.set("X-Account-Security-Key", serviceKey);
    }

    public record StatusResponse(String status) { }
    public record OperationResponse(boolean success, String status) { }
    public record EmailChangeResponse(String email, String name, String token, long expiresAtEpochSeconds) { }
    public record RecoveryResponse(boolean success, String status) { }
    public record AccountRecoveryResponse(boolean success, String status, String email, String name) { }
    public record RecoveryEmailOverview(String recoveryEmail, RecoveryEmailRequestSummary ownRequest,
            java.util.List<RecoveryEmailConsentSummary> consentRequests) { }
    public record RecoveryEmailRequestSummary(String id, String recoveryEmail, String status,
            java.time.Instant createdAt) { }
    public record RecoveryEmailConsentSummary(String id, String requesterName, String recoveryEmail,
            java.time.Instant createdAt) { }
    public record RecoveryEmailAction(String requestId, String status) { }
    public record ActivityEvent(String type, String description, java.time.Instant occurredAt) { }
    public record ActivityPage(java.util.List<ActivityEvent> events, int page, int totalPages, long totalEvents) { }
    public record MfaStatus(boolean enabled, int recoveryCodesRemaining) { }
    public record MfaSetup(String secret, String otpauthUri) { }
    public record MfaConfirm(boolean enabled, java.util.List<String> recoveryCodes) { }
    public record TransactionReport(String id, String usuarioId, String correo, String nombreUsuario,
            String servicio, String operacionId, String motivo, String detalle, String imagenData,
            String estado, String notaRevision, java.time.Instant createdAt, java.time.Instant updatedAt) { }
    private record PasswordValidationRequest(String currentPassword, String newPassword) { }
    private record PasswordChangeRequest(String passwordHash) { }
    private record EmailChangeRequest(String email) { }
    private record RecoveryRequest(String email) { }
    private record RecoveryVerifyRequest(String email, String code) { }
    private record RecoveryResetRequest(String email, String code, String newPassword) { }
    private record RecoveryEmailSetupRequest(String email) { }
    private record RecoveryEmailVerifyRequest(String requestId, String code) { }
    private record RecoveryEmailConsentRequest(String requestId, boolean approved, String code) { }
    private record CodeRequest(String code) { }
    private record TransactionReportRequest(
            String servicio, String operacionId, String motivo, String detalle, String imagenData) { }
    private record UpdateTransactionReportRequest(String id, String estado, String nota) { }
}
