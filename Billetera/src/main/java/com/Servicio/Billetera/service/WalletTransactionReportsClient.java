package com.Servicio.Billetera.service;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;

@Service
public class WalletTransactionReportsClient {

    private final RestClient client;
    private final String accesoUrl;
    private final String serviceKey;

    public WalletTransactionReportsClient(
            @Value("${app.acceso.internal-url:${app.acceso.base-url:http://localhost:8080}}") String accesoUrl,
            @Value("${app.account.security-api-key:}") String serviceKey) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(3));
        factory.setReadTimeout(Duration.ofSeconds(6));
        this.client = RestClient.builder()
                .requestFactory(factory)
                .requestInterceptor((request, body, execution) -> {
                    String correlationId = MDC.get("correlationId");
                    if (correlationId != null && !correlationId.isBlank()) {
                        request.getHeaders().set("X-Correlation-ID", correlationId);
                    }
                    return execution.execute(request, body);
                })
                .build();
        this.accesoUrl = accesoUrl.replaceAll("/+$", "");
        this.serviceKey = serviceKey;
    }

    public List<UserReport> listWalletReports(String token) {
        requireConfig(token);
        List<UserReport> result = client.get()
                .uri(accesoUrl + "/api/internal/account-security/transaction-reports/billetera")
                .headers(headers -> addHeaders(headers, token))
                .retrieve()
                .body(new ParameterizedTypeReference<>() { });
        return result == null ? List.of() : result;
    }

    public UserReport updateWalletReport(String token, String id, String estado, String nota) {
        requireConfig(token);
        return client.post()
                .uri(accesoUrl + "/api/internal/account-security/transaction-reports/billetera/actualizar")
                .headers(headers -> addHeaders(headers, token))
                .contentType(MediaType.APPLICATION_JSON)
                .body(new UpdateRequest(id, estado, nota))
                .retrieve()
                .body(UserReport.class);
    }

    private void requireConfig(String token) {
        if (!StringUtils.hasText(token)) {
            throw new IllegalStateException("No se encontró una sesión autenticada.");
        }
        if (!StringUtils.hasText(serviceKey)) {
            throw new IllegalStateException("Falta configurar ACCOUNT_SECURITY_API_KEY en Billetera.");
        }
    }

    private void addHeaders(HttpHeaders headers, String token) {
        headers.setBearerAuth(token);
        headers.set("X-Account-Security-Key", serviceKey);
    }

    private record UpdateRequest(String id, String estado, String nota) { }

    public record UserReport(
            String id,
            String usuarioId,
            String correo,
            String nombreUsuario,
            String servicio,
            String operacionId,
            String motivo,
            String detalle,
            String imagenData,
            String estado,
            String notaRevision,
            Instant createdAt,
            Instant updatedAt) { }
}
