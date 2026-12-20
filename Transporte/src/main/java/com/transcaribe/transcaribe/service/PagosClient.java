package com.transcaribe.transcaribe.service;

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

    public PagosClient(
            @Value("${PAGOS_INTERNAL_URL:${app.pagos.base-url}}") String pagosUrl,
            @Value("${app.pagos.api-key:}") String serviceKey) {
        this.pagosUrl = pagosUrl.replaceAll("/+$", "");
        this.serviceKey = serviceKey;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(2));
        factory.setReadTimeout(Duration.ofSeconds(4));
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
        return validar(client.post().uri(pagosUrl + "/api/pagos")
                .header("X-Pagos-Service-Key", serviceKey)
                .body(new Solicitud(referencia, monto, "COP", descripcion, pagador, metodoPago))
                .retrieve().body(Resultado.class));
    }

    public Resultado consultar(String idProveedor) {
        validarConfiguracion();
        return validar(client.get().uri(pagosUrl + "/api/pagos/{idProveedor}", idProveedor)
                .header("X-Pagos-Service-Key", serviceKey)
                .retrieve().body(Resultado.class));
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

    private record Solicitud(String referencia, BigDecimal monto, String moneda,
            String descripcion, String pagador, String metodoPago) { }

    public record Resultado(String idProveedor, String estado, String urlPago) { }
}
