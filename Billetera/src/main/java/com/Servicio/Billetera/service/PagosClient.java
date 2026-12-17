package com.Servicio.Billetera.service;

import java.math.BigDecimal;
import java.time.Duration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;

@Component
public class PagosClient {

    private final RestClient restClient;
    private final String pagosUrl;
    private final String serviceKey;

    public PagosClient(@Value("${PAGOS_INTERNAL_URL:${app.pagos.base-url}}") String pagosUrl,
            @Value("${app.pagos.api-key:}") String serviceKey) {
        this.pagosUrl = pagosUrl.replaceAll("/+$", "");
        this.serviceKey = serviceKey;
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(Duration.ofSeconds(2));
        requestFactory.setReadTimeout(Duration.ofSeconds(3));
        this.restClient = RestClient.builder().requestFactory(requestFactory)
                .requestInterceptor((request, body, execution) -> {
                    String correlationId = MDC.get("correlationId");
                    if (correlationId != null && !correlationId.isBlank()) {
                        request.getHeaders().set("X-Correlation-ID", correlationId);
                    }
                    return execution.execute(request, body);
                }).build();
    }

    public ResultadoPago iniciar(
            String referencia,
            BigDecimal monto,
            String descripcion,
            String pagador) {
        requireServiceKey();
        ResultadoPago resultado = restClient.post()
                .uri(pagosUrl + "/api/pagos")
                .header("X-Pagos-Service-Key", serviceKey)
                .body(new SolicitudPago(referencia, monto, "COP", descripcion, pagador))
                .retrieve()
                .body(ResultadoPago.class);
        return validar(resultado);
    }

    public ResultadoPago consultar(String idProveedor) {
        requireServiceKey();
        ResultadoPago resultado = restClient.get()
                .uri(pagosUrl + "/api/pagos/{idProveedor}", idProveedor)
                .header("X-Pagos-Service-Key", serviceKey)
                .retrieve()
                .body(ResultadoPago.class);
        ResultadoPago validado = validar(resultado);
        if (!idProveedor.equals(validado.idProveedor())) {
            throw new IllegalStateException("Pagos devolvió un resultado para otro identificador.");
        }
        return validado;
    }

    public void validarConfiguracion() {
        requireServiceKey();
    }

    private void requireServiceKey() {
        if (!StringUtils.hasText(serviceKey)) {
            throw new IllegalStateException("Configura PAGOS_SERVICE_API_KEY para conectar con Pagos.");
        }
    }

    private static ResultadoPago validar(ResultadoPago resultado) {
        if (resultado == null || !StringUtils.hasText(resultado.idProveedor())
                || !StringUtils.hasText(resultado.estado())) {
            throw new IllegalStateException("Pagos devolvió una respuesta incompleta.");
        }
        return resultado;
    }

    private record SolicitudPago(
            String referencia,
            BigDecimal monto,
            String moneda,
            String descripcion,
            String pagador) {
    }

    public record ResultadoPago(String idProveedor, String estado, String urlPago) {
    }
}
