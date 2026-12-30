package com.Servicio.RecargasMovil.service;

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
import org.springframework.web.client.RestClient;

@Service
public class CommunicationsClient {

    private final RestClient client;
    private final String communicationsUrl;

    public CommunicationsClient(
            @Value("${app.comunicaciones.base-url:http://localhost:8089}") String communicationsUrl) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(Duration.ofSeconds(3));
        requestFactory.setReadTimeout(Duration.ofSeconds(5));
        this.client = RestClient.builder()
                .requestFactory(requestFactory)
                .requestInterceptor((request, body, execution) -> {
                    String correlationId = MDC.get("correlationId");
                    if (correlationId != null && !correlationId.isBlank()) {
                        request.getHeaders().set("X-Correlation-ID", correlationId);
                    }
                    return execution.execute(request, body);
                })
                .build();
        this.communicationsUrl = communicationsUrl;
    }

    public void send(String accessToken, SendMessageRequest request) {
        client.post()
                .uri(communicationsUrl + "/api/admin/messages")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                .contentType(MediaType.APPLICATION_JSON)
                .body(request)
                .retrieve()
                .toBodilessEntity();
    }

    public void sendBatch(String accessToken, List<SendMessageRequest> messages, String serviceCode) {
        client.post()
                .uri(communicationsUrl + "/api/admin/messages/batch")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                .contentType(MediaType.APPLICATION_JSON)
                .body(new BatchSendRequest(messages, serviceCode))
                .retrieve()
                .toBodilessEntity();
    }

    public HistoryResponse history(String accessToken, int page, String serviceCode) {
        return history(accessToken, page, 5, serviceCode);
    }

    public HistoryResponse history(String accessToken, int page, int size, String serviceCode) {
        int safeSize = Math.min(Math.max(size, 1), 50);
        return client.get()
                .uri(communicationsUrl + "/api/admin/messages?page={page}&size={size}&service={service}",
                        Math.max(0, page), safeSize, serviceCode)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                .retrieve()
                .body(new ParameterizedTypeReference<>() { });
    }

    public record SendMessageRequest(
            String recipientId,
            String recipientName,
            String subject,
            String body,
            String imageData,
            String imageContentType,
            String category,
            String serviceCode) { }

    private record BatchSendRequest(List<SendMessageRequest> messages, String serviceCode) { }

    public record HistoryMessage(
            String id,
            String recipientName,
            String recipientId,
            String subject,
            String body,
            boolean hasImage,
            String imageContentType,
            String category,
            Instant readAt,
            Instant createdAt,
            String serviceCode,
            String service,
            String senderName,
            String senderRole) { }

    public record HistoryResponse(List<HistoryMessage> messages, long total, int page, int totalPages) { }
}
