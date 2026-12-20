package com.Servicio.Pagos.proveedor;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;

import com.Servicio.Pagos.dominio.EstadoPago;
import com.Servicio.Pagos.model.PagoPersistido;

@Component
@ConditionalOnProperty(name = "pagos.proveedor", havingValue = "simulado")
public class ProveedorSimulado implements ProveedorPago, SimuladorPago {

    private static final Logger LOGGER = LoggerFactory.getLogger(ProveedorSimulado.class);
    private static final BigDecimal MONTO_MAXIMO = new BigDecimal("1000000");

    private final AlmacenPagos almacen;
    private final ScheduledExecutorService aprobadorAutomatico =
            Executors.newSingleThreadScheduledExecutor(runnable -> {
                Thread thread = new Thread(runnable, "pagos-aprobacion-automatica");
                thread.setDaemon(true);
                return thread;
            });
    private final long demoraAprobacionSegundos;

    @Autowired
    public ProveedorSimulado(
            AlmacenPagos almacen,
            @Value("${pagos.simulacion.aprobacion-automatica-segundos:0}") long demoraAprobacionSegundos) {
        this.almacen = almacen;
        this.demoraAprobacionSegundos = validarDemora(demoraAprobacionSegundos);
    }

    /** Keeps isolated provider unit tests independent from MongoDB. */
    ProveedorSimulado(long demoraAprobacionSegundos) {
        this(new AlmacenPagosEnMemoria(), demoraAprobacionSegundos);
    }

    @Override
    public String nombre() {
        return "simulado";
    }

    @Override
    public ResultadoInicio iniciar(SolicitudPago solicitud) {
        validarSolicitud(solicitud);
        PagoPersistido existing = almacen.buscarPorReferencia(solicitud.referencia()).orElse(null);
        if (existing != null) {
            return resultadoIdempotente(existing, solicitud);
        }

        Instant now = Instant.now();
        EstadoPago initialState = solicitud.monto().compareTo(MONTO_MAXIMO) > 0
                ? EstadoPago.RECHAZADO
                : (demoraAprobacionSegundos == 0 ? EstadoPago.APROBADO : EstadoPago.PENDIENTE);
        String origin = initialState == EstadoPago.PENDIENTE
                ? "SOLICITUD_RECIBIDA"
                : initialState == EstadoPago.RECHAZADO ? "RECHAZO_SIMULADO" : "APROBACION_SIMULADA";
        PagoPersistido created = PagoPersistido.nuevo(
                UUID.randomUUID().toString(), solicitud, initialState, now, origin);
        try {
            almacen.insertar(created);
        } catch (DuplicateKeyException duplicate) {
            PagoPersistido raced = almacen.buscarPorReferencia(solicitud.referencia()).orElse(null);
            if (raced == null) {
                throw duplicate;
            }
            return resultadoIdempotente(raced, solicitud);
        }

        if (initialState == EstadoPago.PENDIENTE) {
            programarAprobacion(created);
        }
        return created.resultadoInicio();
    }

    @Override
    public EstadoPago consultar(String idProveedor) {
        return obtenerPago(idProveedor).getEstado();
    }

    @Override
    public EstadoPago simularResultado(String idProveedor, EstadoPago estadoFinal) {
        if (estadoFinal != EstadoPago.APROBADO
                && estadoFinal != EstadoPago.RECHAZADO
                && estadoFinal != EstadoPago.CANCELADO) {
            throw new IllegalArgumentException(
                    "El resultado simulado debe ser APROBADO, RECHAZADO o CANCELADO.");
        }
        return cambiarEstadoPendiente(idProveedor, estadoFinal, "RESULTADO_SIMULADO");
    }

    @EventListener(ApplicationReadyEvent.class)
    void recuperarAprobacionesPendientes() {
        almacen.buscarPendientes().forEach(this::programarAprobacion);
    }

    private EstadoPago cambiarEstadoPendiente(String idProveedor, EstadoPago nuevoEstado, String origen) {
        Instant now = Instant.now();
        PagoPersistido updated = almacen.cambiarEstadoPendiente(idProveedor, nuevoEstado, now, origen)
                .orElse(null);
        if (updated != null) {
            LOGGER.info("Transición de pago: providerId={}, estado={}, origen={}",
                    idProveedor, nuevoEstado, origen);
            return updated.getEstado();
        }

        PagoPersistido current = almacen.buscarPorId(idProveedor).orElseThrow(PagoNoEncontradoException::new);
        throw new TransicionPagoInvalidaException(current.getEstado(), nuevoEstado);
    }

    private void programarAprobacion(PagoPersistido pago) {
        long demoraTotalMillis = TimeUnit.SECONDS.toMillis(demoraAprobacionSegundos);
        long transcurridoMillis = Math.max(0, Duration.between(pago.getCreadoEn(), Instant.now()).toMillis());
        long demoraRestanteMillis = Math.max(0, demoraTotalMillis - transcurridoMillis);
        aprobadorAutomatico.schedule(
                () -> aprobarSiSiguePendiente(pago.getId()), demoraRestanteMillis, TimeUnit.MILLISECONDS);
    }

    private void aprobarSiSiguePendiente(String idProveedor) {
        try {
            almacen.cambiarEstadoPendiente(
                    idProveedor, EstadoPago.APROBADO, Instant.now(), "APROBACION_AUTOMATICA");
        } catch (RuntimeException exception) {
            LOGGER.error("No se pudo completar la aprobación automática del pago {}.", idProveedor, exception);
        }
    }

    private PagoPersistido obtenerPago(String idProveedor) {
        if (idProveedor == null || idProveedor.isBlank()) {
            throw new PagoNoEncontradoException();
        }
        return almacen.buscarPorId(idProveedor).orElseThrow(PagoNoEncontradoException::new);
    }

    private static ResultadoInicio resultadoIdempotente(PagoPersistido existing, SolicitudPago solicitud) {
        if (!mismaSolicitud(existing.solicitud(), solicitud)) {
            throw new ReferenciaPagoDuplicadaException(solicitud.referencia());
        }
        return existing.resultadoInicio();
    }

    private static void validarSolicitud(SolicitudPago solicitud) {
        if (solicitud == null || solicitud.monto() == null || solicitud.monto().signum() <= 0) {
            throw new IllegalArgumentException("La solicitud y el monto del pago deben ser válidos.");
        }
    }

    private static long validarDemora(long demoraAprobacionSegundos) {
        if (demoraAprobacionSegundos < 0) {
            throw new IllegalArgumentException("La demora de aprobación no puede ser negativa.");
        }
        return demoraAprobacionSegundos;
    }

    @PreDestroy
    void cerrarAprobadorAutomatico() {
        aprobadorAutomatico.shutdownNow();
    }

    private static boolean mismaSolicitud(SolicitudPago original, SolicitudPago nueva) {
        return original.referencia().equals(nueva.referencia())
                && original.monto().compareTo(nueva.monto()) == 0
                && original.moneda().equals(nueva.moneda())
                && original.descripcion().equals(nueva.descripcion())
                && original.pagador().equals(nueva.pagador())
                && java.util.Objects.equals(original.metodoPago(), nueva.metodoPago());
    }

    public static class PagoNoEncontradoException extends IllegalArgumentException {
        private static final long serialVersionUID = 1L;

        public PagoNoEncontradoException() {
            super("No existe un pago con el ID de proveedor indicado.");
        }
    }

    public static class TransicionPagoInvalidaException extends IllegalStateException {
        private static final long serialVersionUID = 1L;

        public TransicionPagoInvalidaException(EstadoPago estadoActual, EstadoPago estadoSolicitado) {
            super("No se puede cambiar el pago de " + estadoActual + " a " + estadoSolicitado + ".");
        }
    }

    public static class ReferenciaPagoDuplicadaException extends IllegalArgumentException {
        private static final long serialVersionUID = 1L;

        public ReferenciaPagoDuplicadaException(String referencia) {
            super("La referencia " + referencia + " ya está asociada a una solicitud de pago diferente.");
        }
    }
}
