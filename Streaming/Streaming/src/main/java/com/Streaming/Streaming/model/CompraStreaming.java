package com.Streaming.Streaming.model;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * Compra de un plan de streaming. El código de activación nunca se guarda en claro:
 * solo se conserva su hash, y el código real viaja únicamente por correo.
 */
@Document(collection = "compras_streaming")
@CompoundIndex(name = "compras_usuario_fecha_idx", def = "{'usuarioId': 1, 'fecha': -1}")
@CompoundIndex(name = "compras_estado_fecha_idx", def = "{'estado': 1, 'fecha': 1}")
public class CompraStreaming {

    /** Estados de la compra. */
    public static final String STATUS_PROCESSING = "PROCESANDO";
    public static final String STATUS_PAYMENT_PENDING = "PAGO_PENDIENTE";
    /** Pago aprobado: el código ya se emitió (o está por reenviarse) y falta activarlo. */
    public static final String STATUS_PAID = "PAGADA";
    public static final String STATUS_ACTIVATED = "ACTIVADA";
    public static final String STATUS_REJECTED = "RECHAZADA";

    /** Marca temporal del pago antes de recibir respuesta de Pagos. */
    public static final String PAYMENT_INITIATING = "INICIANDO";

    /** Estados de la entrega del correo con el código. */
    public static final String MAIL_PENDING = "PENDIENTE";
    public static final String MAIL_SENT = "ENVIADO";
    public static final String MAIL_FAILED = "FALLIDO";

    @Id
    private String operacionId;

    private String usuarioId;
    private String nombreCliente;
    private String correo;

    private String planId;
    private PlataformaStreaming plataforma;
    private String planNombre;
    private BigDecimal monto;
    private int duracionDias = 30;

    private String estado = STATUS_PROCESSING;
    private String idPagoProveedor;
    private String estadoPago = PAYMENT_INITIATING;

    private String estadoCorreo;
    private int intentosCorreo;
    private LocalDateTime correoBloqueadoHasta;

    @Indexed(name = "compras_codigo_hash_idx", unique = true, sparse = true)
    private String codigoHash;
    private LocalDateTime codigoEmitidoEn;

    private LocalDateTime activadaEn;
    private LocalDateTime venceEn;

    @Indexed(name = "compras_fecha_idx")
    private LocalDateTime fecha = LocalDateTime.now();
    private LocalDateTime actualizadaEn = LocalDateTime.now();

    /** Una suscripción activada sigue vigente hasta su fecha de vencimiento. */
    public boolean estaVigente(LocalDateTime ahora) {
        return STATUS_ACTIVATED.equals(estado) && venceEn != null && venceEn.isAfter(ahora);
    }

    public String getOperacionId() { return operacionId; }
    public void setOperacionId(String operacionId) { this.operacionId = operacionId; }

    public String getUsuarioId() { return usuarioId; }
    public void setUsuarioId(String usuarioId) { this.usuarioId = usuarioId; }

    public String getNombreCliente() { return nombreCliente; }
    public void setNombreCliente(String nombreCliente) { this.nombreCliente = nombreCliente; }

    public String getCorreo() { return correo; }
    public void setCorreo(String correo) { this.correo = correo; }

    public String getPlanId() { return planId; }
    public void setPlanId(String planId) { this.planId = planId; }

    public PlataformaStreaming getPlataforma() { return plataforma; }
    public void setPlataforma(PlataformaStreaming plataforma) { this.plataforma = plataforma; }

    public String getPlanNombre() { return planNombre; }
    public void setPlanNombre(String planNombre) { this.planNombre = planNombre; }

    public BigDecimal getMonto() { return monto; }
    public void setMonto(BigDecimal monto) { this.monto = monto; }

    public int getDuracionDias() { return duracionDias; }
    public void setDuracionDias(int duracionDias) { this.duracionDias = duracionDias; }

    public String getEstado() { return estado; }
    public void setEstado(String estado) { this.estado = estado; }

    public String getIdPagoProveedor() { return idPagoProveedor; }
    public void setIdPagoProveedor(String idPagoProveedor) { this.idPagoProveedor = idPagoProveedor; }

    public String getEstadoPago() { return estadoPago; }
    public void setEstadoPago(String estadoPago) { this.estadoPago = estadoPago; }

    public String getEstadoCorreo() { return estadoCorreo; }
    public void setEstadoCorreo(String estadoCorreo) { this.estadoCorreo = estadoCorreo; }

    public int getIntentosCorreo() { return intentosCorreo; }
    public void setIntentosCorreo(int intentosCorreo) { this.intentosCorreo = intentosCorreo; }

    public LocalDateTime getCorreoBloqueadoHasta() { return correoBloqueadoHasta; }
    public void setCorreoBloqueadoHasta(LocalDateTime correoBloqueadoHasta) {
        this.correoBloqueadoHasta = correoBloqueadoHasta;
    }

    public String getCodigoHash() { return codigoHash; }
    public void setCodigoHash(String codigoHash) { this.codigoHash = codigoHash; }

    public LocalDateTime getCodigoEmitidoEn() { return codigoEmitidoEn; }
    public void setCodigoEmitidoEn(LocalDateTime codigoEmitidoEn) { this.codigoEmitidoEn = codigoEmitidoEn; }

    public LocalDateTime getActivadaEn() { return activadaEn; }
    public void setActivadaEn(LocalDateTime activadaEn) { this.activadaEn = activadaEn; }

    public LocalDateTime getVenceEn() { return venceEn; }
    public void setVenceEn(LocalDateTime venceEn) { this.venceEn = venceEn; }

    public LocalDateTime getFecha() { return fecha; }
    public void setFecha(LocalDateTime fecha) { this.fecha = fecha; }

    public LocalDateTime getActualizadaEn() { return actualizadaEn; }
    public void setActualizadaEn(LocalDateTime actualizadaEn) { this.actualizadaEn = actualizadaEn; }
}
