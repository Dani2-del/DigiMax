package com.Juegos.Juegos.service;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.Juegos.Juegos.model.CompraJuego;
import com.Juegos.Juegos.repository.CompraJuegoRepository;

@Component
public class ConciliacionJuegosService {
    private static final Logger LOGGER = LoggerFactory.getLogger(ConciliacionJuegosService.class);
    private final CompraJuegoRepository compras;
    private final ComprasJuegosService servicio;
    public ConciliacionJuegosService(CompraJuegoRepository compras, ComprasJuegosService servicio) {
        this.compras = compras;
        this.servicio = servicio;
    }

    @Scheduled(fixedDelayString = "${app.juegos.reconcile-delay-ms:15000}",
            initialDelayString = "${app.juegos.reconcile-initial-delay-ms:20000}")
    public void conciliar() {
        List<CompraJuego> pendientes = compras.findTop50ByEstadoInOrderByFechaAsc(
                List.of(CompraJuego.PROCESSING, CompraJuego.PENDING));
        for (CompraJuego compra : pendientes) {
            try {
                servicio.conciliarPago(compra);
            } catch (RuntimeException exception) {
                LOGGER.warn("No se pudo conciliar la compra de juegos {}: {}",
                        compra.getOperacionId(), exception.getMessage());
            }
        }
        List<CompraJuego> pagadasSinCodigo = compras.findTop50ByEstadoAndCodigoDemoIsNullOrderByFechaAsc(CompraJuego.PAID);
        for (CompraJuego compra : pagadasSinCodigo) {
            try {
                servicio.generarCodigoDemoSiFalta(compra);
            } catch (RuntimeException exception) {
                LOGGER.warn("No se pudo completar el código demo de la compra {}: {}",
                        compra.getOperacionId(), exception.getMessage());
            }
        }
    }
}
