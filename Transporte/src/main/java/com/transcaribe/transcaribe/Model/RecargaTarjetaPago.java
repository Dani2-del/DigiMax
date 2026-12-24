package com.transcaribe.transcaribe.Model;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.CompoundIndexes;
import org.springframework.data.mongodb.core.mapping.Document;

@Document(collection = "recargas_tarjeta_pago")
@CompoundIndexes({
    @CompoundIndex(name = "recarga_usuario_operacion_idx", def = "{'usuarioId': 1, 'operationId': 1}"),
    @CompoundIndex(name = "recarga_estado_actualizacion_idx", def = "{'estado': 1, 'actualizadoEn': 1}")
})
public class RecargaTarjetaPago {

    @Id
    private String id;
    private String usuarioId;
    private String operationId;
    private String numeroTarjeta;
    private SistemaTransporte sistemaTransporte;
    private BigDecimal monto;
    private Integer cantidadPasajes;
    private String metodoPago;
    private String correoPagador;
    private String nombrePagador;
    private String idPagoProveedor;
    private String estado;
    private String urlPago;
    private boolean notificacionEnviada;
    private LocalDateTime creadoEn;
    private LocalDateTime actualizadoEn;

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getUsuarioId() { return usuarioId; }
    public void setUsuarioId(String usuarioId) { this.usuarioId = usuarioId; }
    public String getOperationId() { return operationId; }
    public void setOperationId(String operationId) { this.operationId = operationId; }
    public String getNumeroTarjeta() { return numeroTarjeta; }
    public void setNumeroTarjeta(String numeroTarjeta) { this.numeroTarjeta = numeroTarjeta; }
    public SistemaTransporte getSistemaTransporte() { return sistemaTransporte; }
    public void setSistemaTransporte(SistemaTransporte sistemaTransporte) { this.sistemaTransporte = sistemaTransporte; }
    public BigDecimal getMonto() { return monto; }
    public void setMonto(BigDecimal monto) { this.monto = monto; }
    public Integer getCantidadPasajes() { return cantidadPasajes; }
    public void setCantidadPasajes(Integer cantidadPasajes) { this.cantidadPasajes = cantidadPasajes; }
    public String getMetodoPago() { return metodoPago; }
    public void setMetodoPago(String metodoPago) { this.metodoPago = metodoPago; }
    public String getCorreoPagador() { return correoPagador; }
    public void setCorreoPagador(String correoPagador) { this.correoPagador = correoPagador; }
    public String getNombrePagador() { return nombrePagador; }
    public void setNombrePagador(String nombrePagador) { this.nombrePagador = nombrePagador; }
    public String getIdPagoProveedor() { return idPagoProveedor; }
    public void setIdPagoProveedor(String idPagoProveedor) { this.idPagoProveedor = idPagoProveedor; }
    public String getEstado() { return estado; }
    public void setEstado(String estado) { this.estado = estado; }
    public String getUrlPago() { return urlPago; }
    public void setUrlPago(String urlPago) { this.urlPago = urlPago; }
    public boolean isNotificacionEnviada() { return notificacionEnviada; }
    public void setNotificacionEnviada(boolean notificacionEnviada) { this.notificacionEnviada = notificacionEnviada; }
    public LocalDateTime getCreadoEn() { return creadoEn; }
    public void setCreadoEn(LocalDateTime creadoEn) { this.creadoEn = creadoEn; }
    public LocalDateTime getActualizadoEn() { return actualizadoEn; }
    public void setActualizadoEn(LocalDateTime actualizadoEn) { this.actualizadoEn = actualizadoEn; }
}
