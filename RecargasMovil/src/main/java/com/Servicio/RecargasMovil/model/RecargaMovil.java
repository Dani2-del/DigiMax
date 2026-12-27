package com.Servicio.RecargasMovil.model;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

@Document(collection = "recargas_movil")
@CompoundIndex(name = "recargas_estado_fecha_idx", def = "{'estado': 1, 'fecha': 1}")
@CompoundIndex(name = "recargas_usuario_fecha_idx", def = "{'usuarioId': 1, 'fecha': -1}")
public class RecargaMovil {

    public static final String STATUS_PROCESSING = "PROCESANDO";
    public static final String STATUS_PAYMENT_PENDING = "PAGO_PENDIENTE";
    public static final String PAYMENT_INITIATING = "INICIANDO";
    public static final String STATUS_SIMULATED = "SIMULADA";
    public static final String STATUS_REJECTED = "RECHAZADA";

    @Id
    private String operacionId;

    private Long numeroTransaccion;
    private String usuarioId;
    private String lineaId;
    private String telefono;
    private String operador;
    private String paquete;
    private BigDecimal monto;
    private String estado = STATUS_PROCESSING;
    private String idPagoProveedor;
    private String estadoPago;
    private String pagador;
    @Indexed(name = "recargas_fecha_idx")
    private LocalDateTime fecha = LocalDateTime.now();

    public String getOperacionId() { return operacionId; }
    public void setOperacionId(String operacionId) { this.operacionId = operacionId; }

    public Long getNumeroTransaccion() { return numeroTransaccion; }
    public void setNumeroTransaccion(Long numeroTransaccion) { this.numeroTransaccion = numeroTransaccion; }

    public String getUsuarioId() { return usuarioId; }
    public void setUsuarioId(String usuarioId) { this.usuarioId = usuarioId; }

    public String getLineaId() { return lineaId; }
    public void setLineaId(String lineaId) { this.lineaId = lineaId; }

    public String getTelefono() { return telefono; }
    public void setTelefono(String telefono) { this.telefono = telefono; }

    public String getOperador() { return operador; }
    public void setOperador(String operador) { this.operador = operador; }

    public String getPaquete() { return paquete; }
    public void setPaquete(String paquete) { this.paquete = paquete; }

    public BigDecimal getMonto() { return monto; }
    public void setMonto(BigDecimal monto) { this.monto = monto; }

    public String getEstado() { return estado; }
    public void setEstado(String estado) { this.estado = estado; }

    public String getIdPagoProveedor() { return idPagoProveedor; }
    public void setIdPagoProveedor(String idPagoProveedor) { this.idPagoProveedor = idPagoProveedor; }

    public String getEstadoPago() { return estadoPago; }
    public void setEstadoPago(String estadoPago) { this.estadoPago = estadoPago; }

    public String getPagador() { return pagador; }
    public void setPagador(String pagador) { this.pagador = pagador; }

    public LocalDateTime getFecha() { return fecha; }
    public void setFecha(LocalDateTime fecha) { this.fecha = fecha; }
}
