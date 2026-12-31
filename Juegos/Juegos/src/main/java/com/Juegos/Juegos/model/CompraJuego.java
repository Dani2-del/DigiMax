package com.Juegos.Juegos.model;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.mapping.Document;

@Document(collection = "compras_juegos")
@CompoundIndex(name = "juegos_usuario_fecha_idx", def = "{'usuarioId': 1, 'fecha': -1}")
@CompoundIndex(name = "juegos_estado_fecha_idx", def = "{'estado': 1, 'fecha': 1}")
public class CompraJuego {
    public static final String PROCESSING = "PROCESANDO";
    public static final String PENDING = "PAGO_PENDIENTE";
    public static final String PAID = "PAGADA";
    public static final String REJECTED = "RECHAZADA";

    @Id private String operacionId;
    private String usuarioId;
    private String correo;
    private String tarjetaId;
    private String tarjetaNombre;
    private TipoProductoJuego tipoProducto;
    private CategoriaJuego categoria;
    private PlataformaJuego plataforma;
    private String region;
    private String portadaUrl;
    private BigDecimal valorTarjeta;
    private String monedaValor;
    private BigDecimal monto;
    private String estado = PROCESSING;
    private String estadoPago = "INICIANDO";
    private String idPagoProveedor;
    private String codigoDemo;
    private LocalDateTime fecha = LocalDateTime.now();
    private LocalDateTime actualizadaEn = LocalDateTime.now();

    public String getOperacionId() { return operacionId; }
    public void setOperacionId(String operacionId) { this.operacionId = operacionId; }
    public String getUsuarioId() { return usuarioId; }
    public void setUsuarioId(String usuarioId) { this.usuarioId = usuarioId; }
    public String getCorreo() { return correo; }
    public void setCorreo(String correo) { this.correo = correo; }
    public String getTarjetaId() { return tarjetaId; }
    public void setTarjetaId(String tarjetaId) { this.tarjetaId = tarjetaId; }
    public String getTarjetaNombre() { return tarjetaNombre; }
    public void setTarjetaNombre(String tarjetaNombre) { this.tarjetaNombre = tarjetaNombre; }
    public TipoProductoJuego getTipoProducto() { return tipoProducto; }
    public void setTipoProducto(TipoProductoJuego tipoProducto) { this.tipoProducto = tipoProducto; }
    public CategoriaJuego getCategoria() { return categoria; }
    public void setCategoria(CategoriaJuego categoria) { this.categoria = categoria; }
    public PlataformaJuego getPlataforma() { return plataforma; }
    public void setPlataforma(PlataformaJuego plataforma) { this.plataforma = plataforma; }
    public String getRegion() { return region; }
    public void setRegion(String region) { this.region = region; }
    public String getPortadaUrl() { return portadaUrl; }
    public void setPortadaUrl(String portadaUrl) { this.portadaUrl = portadaUrl; }
    public BigDecimal getValorTarjeta() { return valorTarjeta; }
    public void setValorTarjeta(BigDecimal valorTarjeta) { this.valorTarjeta = valorTarjeta; }
    public String getMonedaValor() { return monedaValor; }
    public void setMonedaValor(String monedaValor) { this.monedaValor = monedaValor; }
    public BigDecimal getMonto() { return monto; }
    public void setMonto(BigDecimal monto) { this.monto = monto; }
    public String getEstado() { return estado; }
    public void setEstado(String estado) { this.estado = estado; }
    public String getEstadoPago() { return estadoPago; }
    public void setEstadoPago(String estadoPago) { this.estadoPago = estadoPago; }
    public String getIdPagoProveedor() { return idPagoProveedor; }
    public void setIdPagoProveedor(String idPagoProveedor) { this.idPagoProveedor = idPagoProveedor; }
    public String getCodigoDemo() { return codigoDemo; }
    public void setCodigoDemo(String codigoDemo) { this.codigoDemo = codigoDemo; }
    public LocalDateTime getFecha() { return fecha; }
    public void setFecha(LocalDateTime fecha) { this.fecha = fecha; }
    public LocalDateTime getActualizadaEn() { return actualizadaEn; }
    public void setActualizadaEn(LocalDateTime actualizadaEn) { this.actualizadaEn = actualizadaEn; }
}
