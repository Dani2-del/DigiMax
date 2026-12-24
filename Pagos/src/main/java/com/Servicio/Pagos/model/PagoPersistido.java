package com.Servicio.Pagos.model;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.mapping.Document;

import com.Servicio.Pagos.dominio.EstadoPago;
import com.Servicio.Pagos.proveedor.ResultadoInicio;
import com.Servicio.Pagos.proveedor.SolicitudPago;

@Document(collection = "pagos")
@CompoundIndex(name = "pago_estado_creado_idx", def = "{'estado': 1, 'creadoEn': 1}")
public class PagoPersistido {

    @Id
    private String id;

    @Indexed(unique = true)
    private String referencia;

    private BigDecimal monto;
    private String moneda;
    private String descripcion;
    private String pagador;
    private String metodoPago;
    private EstadoPago estado;
    private String urlPago;
    private Instant creadoEn;
    private Instant actualizadoEn;
    private List<CambioEstado> historialEstados = new ArrayList<>();

    public static PagoPersistido nuevo(
            String idProveedor, SolicitudPago solicitud, EstadoPago estado, Instant ahora, String origen) {
        PagoPersistido pago = new PagoPersistido();
        pago.id = idProveedor;
        pago.referencia = solicitud.referencia();
        pago.monto = solicitud.monto();
        pago.moneda = solicitud.moneda();
        pago.descripcion = solicitud.descripcion();
        pago.pagador = solicitud.pagador();
        pago.metodoPago = solicitud.metodoPago();
        pago.estado = estado;
        pago.creadoEn = ahora;
        pago.actualizadoEn = ahora;
        pago.historialEstados.add(new CambioEstado(estado, ahora, origen));
        return pago;
    }

    public SolicitudPago solicitud() {
        return new SolicitudPago(referencia, monto, moneda, descripcion, pagador, metodoPago);
    }

    public ResultadoInicio resultadoInicio() {
        return new ResultadoInicio(id, estado, urlPago);
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getReferencia() { return referencia; }
    public void setReferencia(String referencia) { this.referencia = referencia; }
    public BigDecimal getMonto() { return monto; }
    public void setMonto(BigDecimal monto) { this.monto = monto; }
    public String getMoneda() { return moneda; }
    public void setMoneda(String moneda) { this.moneda = moneda; }
    public String getDescripcion() { return descripcion; }
    public void setDescripcion(String descripcion) { this.descripcion = descripcion; }
    public String getPagador() { return pagador; }
    public void setPagador(String pagador) { this.pagador = pagador; }
    public String getMetodoPago() { return metodoPago; }
    public void setMetodoPago(String metodoPago) { this.metodoPago = metodoPago; }
    public EstadoPago getEstado() { return estado; }
    public void setEstado(EstadoPago estado) { this.estado = estado; }
    public String getUrlPago() { return urlPago; }
    public void setUrlPago(String urlPago) { this.urlPago = urlPago; }
    public Instant getCreadoEn() { return creadoEn; }
    public void setCreadoEn(Instant creadoEn) { this.creadoEn = creadoEn; }
    public Instant getActualizadoEn() { return actualizadoEn; }
    public void setActualizadoEn(Instant actualizadoEn) { this.actualizadoEn = actualizadoEn; }
    public List<CambioEstado> getHistorialEstados() { return historialEstados; }
    public void setHistorialEstados(List<CambioEstado> historialEstados) { this.historialEstados = historialEstados; }

    public static class CambioEstado {
        private EstadoPago estado;
        private Instant fecha;
        private String origen;

        public CambioEstado() { }

        public CambioEstado(EstadoPago estado, Instant fecha, String origen) {
            this.estado = estado;
            this.fecha = fecha;
            this.origen = origen;
        }

        public EstadoPago getEstado() { return estado; }
        public void setEstado(EstadoPago estado) { this.estado = estado; }
        public Instant getFecha() { return fecha; }
        public void setFecha(Instant fecha) { this.fecha = fecha; }
        public String getOrigen() { return origen; }
        public void setOrigen(String origen) { this.origen = origen; }
    }
}
