package com.seguridad.seguridad.service;

import java.io.IOException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpRequest;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;

/** Adds the current request trace id to Access calls and records their outcome and latency. */
final class CorrelatedAccessRequestInterceptor implements ClientHttpRequestInterceptor {

    private static final Logger log = LoggerFactory.getLogger(CorrelatedAccessRequestInterceptor.class);
    private static final String CORRELATION_HEADER = "X-Correlation-ID";

    @Override
    public ClientHttpResponse intercept(HttpRequest request, byte[] body, ClientHttpRequestExecution execution)
            throws IOException {
        String correlationId = MDC.get("correlationId");
        if (correlationId != null && !correlationId.isBlank()) {
            request.getHeaders().set(CORRELATION_HEADER, correlationId);
        }

        long started = System.nanoTime();
        try {
            ClientHttpResponse response = execution.execute(request, body);
            long durationMs = (System.nanoTime() - started) / 1_000_000;
            int status = response.getStatusCode().value();
            if (response.getStatusCode().isError()) {
                log.warn("Access call {} {} completed status={} durationMs={}",
                        request.getMethod(), request.getURI().getPath(), status, durationMs);
            } else {
                log.info("Access call {} {} completed status={} durationMs={}",
                        request.getMethod(), request.getURI().getPath(), status, durationMs);
            }
            return response;
        } catch (IOException | RuntimeException exception) {
            long durationMs = (System.nanoTime() - started) / 1_000_000;
            log.warn("Access call {} {} failed durationMs={} cause={}", request.getMethod(),
                    request.getURI().getPath(), durationMs, exception.getClass().getSimpleName());
            throw exception;
        }
    }
}
