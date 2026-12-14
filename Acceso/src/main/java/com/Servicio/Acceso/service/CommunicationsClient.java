package com.Servicio.Acceso.service;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.web.client.RestClient;
import org.slf4j.MDC;

@Service
public class CommunicationsClient {

    private final RestClient client;
    private final String communicationsUrl;

    public CommunicationsClient(
            @Value("${app.services.comunicaciones-url:http://localhost:8089}") String communicationsUrl) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(Duration.ofSeconds(3));
        requestFactory.setReadTimeout(Duration.ofSeconds(5));
        this.client = RestClient.builder().requestFactory(requestFactory)
                .requestInterceptor((request, body, execution) -> {
                    String correlationId = MDC.get("correlationId");
                    if (correlationId != null && !correlationId.isBlank()) {
                        request.getHeaders().set("X-Correlation-ID", correlationId);
                    }
                    return execution.execute(request, body);
                }).build();
        this.communicationsUrl = communicationsUrl;
    }

    public void send(String accessToken, String recipientId, String recipientName, String subject, String body,
            String imageData, String imageContentType, String category) {
        client.post()
                .uri(communicationsUrl + "/api/admin/messages")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                .body(new SendMessageRequest(recipientId, recipientName, subject, body, imageData,
                        imageContentType, category))
                .retrieve()
                .toBodilessEntity();
    }

    public void sendBatch(String accessToken, List<SendMessageRequest> messages) {
        client.post()
                .uri(communicationsUrl + "/api/admin/messages/batch")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                .body(new BatchSendRequest(messages))
                .retrieve()
                .toBodilessEntity();
    }

    public HistoryResponse history(String accessToken, int page) {
        return client.get()
                .uri(communicationsUrl + "/api/admin/messages?page=" + Math.max(0, page))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                .retrieve()
                .body(new ParameterizedTypeReference<>() { });
    }

    public UnreadStatus unreadStatus(String accessToken) {
        return client.get()
                .uri(communicationsUrl + "/api/inbox/unread-status")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                .retrieve()
                .body(UnreadStatus.class);
    }

    public record HistoryMessage(String id, String recipientName, String recipientId, String subject,
            String body, boolean hasImage, String imageContentType, String category, Instant readAt,
            Instant createdAt) { }
    public record HistoryResponse(List<HistoryMessage> messages, long total, int page, int totalPages) { }
    public record UnreadStatus(long unreadCount, String latestMessageId, boolean alertsEnabled) { }
    public record SendMessageRequest(String recipientId, String recipientName, String subject,
            String body, String imageData, String imageContentType, String category) { }
    private record BatchSendRequest(List<SendMessageRequest> messages) { }
}
