package com.Streaming.Streaming.service;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.Streaming.Streaming.model.CompraStreaming;
import com.Streaming.Streaming.repository.CompraStreamingRepository;

/**
 * Cierra lo que haya quedado a medias aunque nadie esté mirando la pantalla: confirma pagos que
 * se aprobaron después de la compra (Pagos aprueba con retraso) y reintenta los correos que
 * fallaron. Así el código llega aunque la persona cierre la página.
 */
@Service
public class ConciliacionService {

    private static final Logger LOGGER = LoggerFactory.getLogger(ConciliacionService.class);
    /** Margen para no pisar compras que se están procesando en ese mismo instante. */
    private static final long MARGEN_PROCESANDO_SEGUNDOS = 30;

    private final CompraStreamingRepository compras;
    private final ComprasService comprasService;
    private final EntregaCodigoService entrega;
    private final Clock clock;
    private final int intentosMaximos;

    public ConciliacionService(
            CompraStreamingRepository compras,
            ComprasService comprasService,
            EntregaCodigoService entrega,
            Clock clock,
            @Value("${app.streaming.max-email-attempts:5}") int intentosMaximos) {
        this.compras = compras;
        this.comprasService = comprasService;
        this.entrega = entrega;
        this.clock = clock;
        this.intentosMaximos = intentosMaximos;
    }

    public void ejecutar() {
        conciliarPagos();
        reintentarEntregas();
    }

    private void conciliarPagos() {
        LocalDateTime limite = LocalDateTime.now(clock).minusSeconds(MARGEN_PROCESANDO_SEGUNDOS);
        List<CompraStreaming> pendientes = compras.findTop50ByEstadoInOrderByFechaAsc(
                List.of(CompraStreaming.STATUS_PROCESSING, CompraStreaming.STATUS_PAYMENT_PENDING));
        for (CompraStreaming compra : pendientes) {
            if (CompraStreaming.STATUS_PROCESSING.equals(compra.getEstado()) && compra.getFecha().isAfter(limite)) {
                continue;
            }
            try {
                comprasService.conciliarPago(compra);
            } catch (RuntimeException exception) {
                LOGGER.warn("No se pudo conciliar el pago de la compra {}: {}",
                        compra.getOperacionId(), exception.getMessage());
            }
        }
    }

    private void reintentarEntregas() {
        List<CompraStreaming> sinEntregar =
                compras.findTop50ByEstadoAndEstadoCorreoInAndIntentosCorreoLessThanOrderByFechaAsc(
                        CompraStreaming.STATUS_PAID,
                        List.of(CompraStreaming.MAIL_PENDING, CompraStreaming.MAIL_FAILED),
                        intentosMaximos);
        for (CompraStreaming compra : sinEntregar) {
            try {
                entrega.emitirYEnviar(compra.getOperacionId());
            } catch (RuntimeException exception) {
                LOGGER.warn("No se pudo reintentar la entrega de la compra {}: {}",
                        compra.getOperacionId(), exception.getMessage());
            }
        }
    }
}
