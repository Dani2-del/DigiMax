package com.Juegos.Juegos.service;

import java.math.BigDecimal;
import java.time.Duration;

import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;

@Component
public class PagosClient {
    private final RestClient client;
    private final String pagosUrl;
    private final String serviceKey;

    public PagosClient(@Value("${PAGOS_INTERNAL_URL:${app.pagos.base-url}}") String pagosUrl,
            @Value("${app.pagos.api-key:}") String serviceKey) {
        this.pagosUrl = pagosUrl.replaceAll("/+$", "");
        this.serviceKey = serviceKey;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(2));
        factory.setReadTimeout(Duration.ofSeconds(3));
        this.client = RestClient.builder().requestFactory(factory).requestInterceptor((request, body, execution) -> {
            String correlationId = MDC.get("correlationId");
            if (correlationId != null && !correlationId.isBlank()) request.getHeaders().set("X-Correlation-ID", correlationId);
            return execution.execute(request, body);
        }).build();
    }

    public ResultadoPago iniciar(String referencia, BigDecimal monto, String descripcion, String pagador) {
        requireKey();
        ResultadoPago result = client.post().uri(pagosUrl + "/api/pagos")
                .header("X-Pagos-Service-Key", serviceKey)
                .body(new SolicitudPago(referencia, monto, "COP", descripcion, pagador))
                .retrieve().body(ResultadoPago.class);
        return validar(result);
    }

    public ResultadoPago consultar(String idPago) {
        requireKey();
        ResultadoPago result = validar(client.get().uri(pagosUrl + "/api/pagos/{id}", idPago)
                .header("X-Pagos-Service-Key", serviceKey).retrieve().body(ResultadoPago.class));
        if (!idPago.equals(result.idProveedor())) throw new IllegalStateException("Pagos devolvió otra referencia.");
        return result;
    }

    private void requireKey() {
        if (!StringUtils.hasText(serviceKey)) throw new IllegalStateException("Configura PAGOS_SERVICE_API_KEY para conectar con Pagos.");
    }
    private static ResultadoPago validar(ResultadoPago result) {
        if (result == null || !StringUtils.hasText(result.idProveedor()) || !StringUtils.hasText(result.estado()))
            throw new IllegalStateException("Pagos devolvió una respuesta incompleta.");
        return result;
    }
    private record SolicitudPago(String referencia, BigDecimal monto, String moneda, String descripcion, String pagador) { }
    public record ResultadoPago(String idProveedor, String estado, String urlPago) { }
}
