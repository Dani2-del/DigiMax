package com.seguridad.seguridad.service;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

@Service
public class AccessSessionsClient {

    private static final ParameterizedTypeReference<List<SessionView>> SESSION_LIST =
            new ParameterizedTypeReference<>() { };

    private final RestClient client;

    public AccessSessionsClient(@Value("${app.acceso.internal-url}") String accessUrl) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(2));
        factory.setReadTimeout(Duration.ofSeconds(3));
        this.client = RestClient.builder()
                .baseUrl(accessUrl)
                .requestFactory(factory)
                .requestInterceptor(new CorrelatedAccessRequestInterceptor())
                .build();
    }

    public List<SessionView> activeSessions(String token) {
        return client.get()
                .uri("/api/account/sessions")
                .header(HttpHeaders.AUTHORIZATION, bearer(token))
                .retrieve()
                .body(SESSION_LIST);
    }

    public RevokeResult closeOne(String token, String sessionId) {
        return client.delete()
                .uri("/api/account/sessions/{id}", sessionId)
                .header(HttpHeaders.AUTHORIZATION, bearer(token))
                .retrieve()
                .body(RevokeResult.class);
    }

    public RevokeResult closeOthers(String token) {
        return client.post()
                .uri("/api/account/sessions/close-others")
                .header(HttpHeaders.AUTHORIZATION, bearer(token))
                .retrieve()
                .body(RevokeResult.class);
    }

    public RevokeResult closeAll(String token) {
        return client.delete()
                .uri("/api/account/sessions")
                .header(HttpHeaders.AUTHORIZATION, bearer(token))
                .retrieve()
                .body(RevokeResult.class);
    }

    public void closeCurrent(String token) {
        client.delete()
                .uri("/api/account/sessions/current")
                .header(HttpHeaders.AUTHORIZATION, bearer(token))
                .retrieve()
                .toBodilessEntity();
    }

    private static String bearer(String token) {
        if (token == null || token.isBlank()) {
            throw new IllegalStateException("No se encontró una sesión de Acceso válida.");
        }
        return "Bearer " + token;
    }

    public record SessionView(String id, String userAgent, Instant createdAt,
            Instant lastActivityAt, Instant expiresAt, boolean current) { }

    public record RevokeResult(int closedSessions, boolean currentSessionClosed) { }
}
