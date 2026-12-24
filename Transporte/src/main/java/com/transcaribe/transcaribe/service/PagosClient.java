package com.transcaribe.transcaribe.service;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.Duration;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Component
public class PagosClient {

    private final RestClient client;
    private final String pagosUrl;
    private final String serviceKey;
    private final ObjectMapper objectMapper;

    public PagosClient(
            @Value("${PAGOS_INTERNAL_URL:${app.pagos.base-url}}") String pagosUrl,
            @Value("${app.pagos.api-key:}") String serviceKey,
            ObjectMapper objectMapper) {
        this.pagosUrl = pagosUrl.replaceAll("/+$", "");
        this.serviceKey = serviceKey;
        this.objectMapper = objectMapper;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(2));
        // Payment persistence can take several seconds during concurrent load.
        // Keep the operation pending only after a real timeout, not a short wait.
        factory.setReadTimeout(Duration.ofSeconds(12));
        this.client = RestClient.builder().requestFactory(factory)
                .requestInterceptor((request, body, execution) -> {
                    String correlationId = MDC.get("correlationId");
                    if (correlationId != null && !correlationId.isBlank()) {
                        request.getHeaders().set("X-Correlation-ID", correlationId);
                    }
                    return execution.execute(request, body);
                }).build();
    }

    public Resultado iniciar(String referencia, BigDecimal monto, String descripcion,
            String pagador, String metodoPago) {
        validarConfiguracion();
        byte[] response = client.post().uri(pagosUrl + "/api/pagos")
                .header("X-Pagos-Service-Key", serviceKey)
                .accept(MediaType.APPLICATION_JSON)
                .body(new Solicitud(referencia, monto, "COP", descripcion, pagador, metodoPago))
                .retrieve().body(byte[].class);
        return validar(parsearResultado(response));
    }

    public Resultado consultar(String idProveedor) {
        validarConfiguracion();
        byte[] response = client.get().uri(pagosUrl + "/api/pagos/{idProveedor}", idProveedor)
                .header("X-Pagos-Service-Key", serviceKey)
                .accept(MediaType.APPLICATION_JSON)
                .retrieve().body(byte[].class);
        return validar(parsearResultado(response));
    }

    public void validarConfiguracion() {
        if (!StringUtils.hasText(serviceKey)) {
            throw new IllegalStateException("Falta configurar PAGOS_SERVICE_API_KEY en Transporte.");
        }
    }

    private static Resultado validar(Resultado value) {
        if (value == null || !StringUtils.hasText(value.idProveedor()) || value.estado() == null) {
            throw new IllegalStateException("Pagos devolvió una respuesta incompleta.");
        }
        return value;
    }

    private Resultado parsearResultado(byte[] response) {
        if (response == null || response.length == 0) {
            throw new RestClientException("Pagos devolvió una respuesta vacía.");
        }
        try {
            return objectMapper.readValue(response, Resultado.class);
        } catch (IOException exception) {
            throw new RestClientException("Pagos devolvió una respuesta que no contiene el resultado JSON esperado.",
                    exception);
        }
    }

    private record Solicitud(String referencia, BigDecimal monto, String moneda,
            String descripcion, String pagador, String metodoPago) { }

    public record Resultado(String idProveedor, String estado, String urlPago) { }
}
