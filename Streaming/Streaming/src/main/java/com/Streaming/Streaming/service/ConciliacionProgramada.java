package com.Streaming.Streaming.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Ejecuta la conciliación cada pocos segundos. Se puede apagar con {@code app.streaming.reconcile-enabled=false}. */
@Component
@ConditionalOnProperty(name = "app.streaming.reconcile-enabled", havingValue = "true", matchIfMissing = true)
public class ConciliacionProgramada {

    private static final Logger LOGGER = LoggerFactory.getLogger(ConciliacionProgramada.class);

    private final ConciliacionService conciliacion;

    public ConciliacionProgramada(ConciliacionService conciliacion) {
        this.conciliacion = conciliacion;
    }

    @Scheduled(
            fixedDelayString = "${app.streaming.reconcile-delay-ms:15000}",
            initialDelayString = "${app.streaming.reconcile-initial-delay-ms:20000}")
    public void ejecutar() {
        try {
            conciliacion.ejecutar();
        } catch (RuntimeException exception) {
            LOGGER.warn("La conciliación de Streaming falló y se reintentará: {}", exception.getMessage());
        }
    }
}
