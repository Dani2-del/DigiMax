package com.Streaming.Streaming.service;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import com.Streaming.Streaming.model.CompraStreaming;
import com.Streaming.Streaming.model.PlanStreaming;
import com.Streaming.Streaming.repository.CompraStreamingRepository;
import com.Streaming.Streaming.repository.PlanStreamingRepository;
import com.Streaming.Streaming.service.PagosClient.ResultadoPago;

/**
 * Compra de planes de streaming. Sigue el mismo patrón que RecargasMovil: cada compra lleva un
 * identificador de operación generado por el formulario (idempotencia), el pago se inicia en
 * Pagos con ese identificador como referencia y el resultado se conserva en la compra. Cuando
 * el pago queda aprobado se emite el código de activación y se envía por correo.
 */
@Service
public class ComprasService {

    private static final Logger LOGGER = LoggerFactory.getLogger(ComprasService.class);
    private static final Pattern OPERACION_VALIDA = Pattern.compile("[A-Za-z0-9._:-]{8,100}");

    private final PlanStreamingRepository planes;
    private final CompraStreamingRepository compras;
    private final CompraTransiciones transiciones;
    private final PagosClient pagosClient;
    private final EntregaCodigoService entrega;
    private final Clock clock;

    public ComprasService(
            PlanStreamingRepository planes,
            CompraStreamingRepository compras,
            CompraTransiciones transiciones,
            PagosClient pagosClient,
            EntregaCodigoService entrega,
            Clock clock) {
        this.planes = planes;
        this.compras = compras;
        this.transiciones = transiciones;
        this.pagosClient = pagosClient;
        this.entrega = entrega;
        this.clock = clock;
    }

    public List<CompraStreaming> historialDelUsuario(String usuarioId) {
        return compras.findByUsuarioIdOrderByFechaDesc(usuarioId);
    }

    public CompraStreaming buscarDelUsuario(String usuarioId, String operacionId) {
        return compras.findById(operacionId)
                .filter(compra -> usuarioId.equals(compra.getUsuarioId()))
                .orElseThrow(() -> new IllegalArgumentException("No se encontró esa compra."));
    }

    public CompraStreaming solicitarCompra(
            String usuarioId, String nombreCliente, String correo, String planId, String operacionId,
            boolean verificacionConfirmada) {
        String clave = operacionValida(operacionId);
        Optional<CompraStreaming> previa = compras.findById(clave);
        if (previa.isPresent()) {
            return reanudar(usuarioId, previa.get());
        }

        PlanStreaming plan = planes.findById(planId == null ? "" : planId)
                .filter(PlanStreaming::isActivo)
                .orElseThrow(() -> new IllegalArgumentException("El plan seleccionado no está disponible."));
        if (plan.isRequiereVerificacion() && !verificacionConfirmada) {
            throw new IllegalArgumentException("Este plan es para estudiantes: confirma que cuentas con la "
                    + "verificación de estudiante de la plataforma (SheerID) para continuar.");
        }
        String pagador = textoObligatorio(correo, "El correo de tu cuenta no es válido.", 254);

        LocalDateTime ahora = LocalDateTime.now(clock);
        CompraStreaming compra = new CompraStreaming();
        compra.setOperacionId(clave);
        compra.setUsuarioId(usuarioId);
        compra.setNombreCliente(StringUtils.hasText(nombreCliente) ? nombreCliente.trim() : null);
        compra.setCorreo(pagador);
        compra.setPlanId(plan.getId());
        compra.setPlataforma(plan.getPlataforma());
        compra.setPlanNombre(plan.getNombre());
        compra.setMonto(plan.getPrecio());
        compra.setDuracionDias(plan.getDuracionDias());
        compra.setEstado(CompraStreaming.STATUS_PROCESSING);
        compra.setEstadoPago(CompraStreaming.PAYMENT_INITIATING);
        compra.setFecha(ahora);
        compra.setActualizadaEn(ahora);
        try {
            compras.insert(compra);
        } catch (DuplicateKeyException exception) {
            CompraStreaming existente = compras.findById(clave)
                    .filter(item -> usuarioId.equals(item.getUsuarioId()))
                    .orElseThrow(() -> exception);
            return conciliarPago(existente);
        }
        return conciliarPago(compra);
    }

    /** Vuelve a consultar el pago de una compra que sigue pendiente (botón o recarga de pantalla). */
    public CompraStreaming refrescar(String usuarioId, String operacionId) {
        CompraStreaming compra = buscarDelUsuario(usuarioId, operacionId);
        return requiereRevision(compra) ? conciliarPago(compra) : compra;
    }

    /**
     * Consulta o inicia el pago en Pagos y aplica el resultado. Si el pago queda aprobado envía el
     * código; un fallo del correo no tumba la compra, porque la conciliación lo reintenta.
     */
    public CompraStreaming conciliarPago(CompraStreaming compra) {
        ResultadoPago resultado = StringUtils.hasText(compra.getIdPagoProveedor())
                ? pagosClient.consultar(compra.getIdPagoProveedor())
                : pagosClient.iniciar(
                        compra.getOperacionId(),
                        compra.getMonto(),
                        descripcionPago(compra),
                        compra.getCorreo());
        Optional<CompraStreaming> transicion = transiciones.aplicarResultadoPago(
                compra.getOperacionId(), resultado.idProveedor(), resultado.estado(), LocalDateTime.now(clock));
        if (transicion.isPresent() && CompraStreaming.STATUS_PAID.equals(transicion.get().getEstado())) {
            try {
                entrega.emitirYEnviar(compra.getOperacionId());
            } catch (RuntimeException exception) {
                LOGGER.warn("No se pudo entregar el código de la compra {}; se reintentará.",
                        compra.getOperacionId(), exception);
            }
        }
        return compras.findById(compra.getOperacionId()).orElse(compra);
    }

    private CompraStreaming reanudar(String usuarioId, CompraStreaming previa) {
        if (!usuarioId.equals(previa.getUsuarioId())) {
            throw new IllegalArgumentException("La operación no pertenece a tu cuenta.");
        }
        return requiereRevision(previa) ? conciliarPago(previa) : previa;
    }

    static boolean requiereRevision(CompraStreaming compra) {
        return CompraStreaming.STATUS_PROCESSING.equals(compra.getEstado())
                || CompraStreaming.STATUS_PAYMENT_PENDING.equals(compra.getEstado());
    }

    private static String descripcionPago(CompraStreaming compra) {
        return "Streaming " + compra.getPlataforma().getNombre() + " · " + compra.getPlanNombre()
                + " (" + compra.getDuracionDias() + " días)";
    }

    private static String operacionValida(String operacionId) {
        if (operacionId == null || !OPERACION_VALIDA.matcher(operacionId.trim()).matches()) {
            throw new IllegalArgumentException("Identificador de operación inválido.");
        }
        return operacionId.trim();
    }

    private static String textoObligatorio(String valor, String error, int maximo) {
        if (!StringUtils.hasText(valor) || valor.trim().length() > maximo) {
            throw new IllegalArgumentException(error);
        }
        return valor.trim();
    }
}
