package com.Streaming.Streaming.service;

import java.time.Duration;
import java.util.List;

import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import com.fasterxml.jackson.annotation.JsonInclude;

/** Cliente HTTP del servicio Correo ({@code POST /api/emails}). */
@Component
public class CorreoClient {

    private final RestClient restClient;
    private final String apiKey;

    public CorreoClient(
            @Value("${app.mail.base-url}") String mailServiceUrl,
            @Value("${app.mail.api-key:}") String apiKey) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(Duration.ofSeconds(3));
        requestFactory.setReadTimeout(Duration.ofSeconds(10));
        this.restClient = RestClient.builder()
                .baseUrl(mailServiceUrl.replaceAll("/+$", ""))
                .requestFactory(requestFactory)
                .requestInterceptor((request, body, execution) -> {
                    String correlationId = MDC.get("correlationId");
                    if (correlationId != null && !correlationId.isBlank()) {
                        request.getHeaders().set("X-Correlation-ID", correlationId);
                    }
                    return execution.execute(request, body);
                })
                .build();
        this.apiKey = apiKey;
    }

    public void enviar(String destinatario, String asunto, String texto, String html) {
        if (!StringUtils.hasText(apiKey)) {
            throw new CorreoException("Configura MAIL_SERVICE_API_KEY para enviar correos.", null);
        }
        try {
            restClient.post()
                    .uri("/api/emails")
                    .header("X-Mail-Service-Key", apiKey)
                    .body(new SolicitudCorreo(List.of(destinatario), asunto, texto, html))
                    .retrieve()
                    .toBodilessEntity();
        } catch (RestClientException exception) {
            throw new CorreoException("No se pudo enviar el correo con el código de activación.", exception);
        }
    }

    public static class CorreoException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        public CorreoException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    private record SolicitudCorreo(List<String> to, String subject, String text, String html) {
    }
}
