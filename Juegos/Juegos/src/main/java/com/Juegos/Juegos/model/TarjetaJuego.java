package com.Juegos.Juegos.model;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.mapping.Document;

@Document(collection = "tarjetas_juegos")
@CompoundIndex(name = "tarjetas_plataforma_activa_idx", def = "{'plataforma': 1, 'activo': 1}")
public class TarjetaJuego {
    @Id private String id;
    private TipoProductoJuego tipoProducto = TipoProductoJuego.TARJETA_REGALO;
    private PlataformaJuego plataforma;
    private String nombre;
    private String descripcion;
    private String region;
    private String monedaValor;
    private BigDecimal valorTarjeta;
    private BigDecimal precioCop;
    private String portadaUrl;
    private String genero;
    private CategoriaJuego categoria;
    private String plataformasDisponibles;
    private byte[] imagenBytes;
    private String imagenContentType;
    private boolean destacado;
    private boolean activo = true;
    private LocalDateTime actualizadaEn = LocalDateTime.now();

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public TipoProductoJuego getTipoProducto() { return tipoProducto; }
    public void setTipoProducto(TipoProductoJuego tipoProducto) { this.tipoProducto = tipoProducto; }
    public PlataformaJuego getPlataforma() { return plataforma; }
    public void setPlataforma(PlataformaJuego plataforma) { this.plataforma = plataforma; }
    public String getNombre() { return nombre; }
    public void setNombre(String nombre) { this.nombre = nombre; }
    public String getDescripcion() { return descripcion; }
    public void setDescripcion(String descripcion) { this.descripcion = descripcion; }
    public String getRegion() { return region; }
    public void setRegion(String region) { this.region = region; }
    public String getMonedaValor() { return monedaValor; }
    public void setMonedaValor(String monedaValor) { this.monedaValor = monedaValor; }
    public BigDecimal getValorTarjeta() { return valorTarjeta; }
    public void setValorTarjeta(BigDecimal valorTarjeta) { this.valorTarjeta = valorTarjeta; }
    public BigDecimal getPrecioCop() { return precioCop; }
    public void setPrecioCop(BigDecimal precioCop) { this.precioCop = precioCop; }
    public String getPortadaUrl() { return portadaUrl; }
    public void setPortadaUrl(String portadaUrl) { this.portadaUrl = portadaUrl; }
    public String getGenero() { return genero; }
    public void setGenero(String genero) { this.genero = genero; }
    public String getPlataformasDisponibles() { return plataformasDisponibles; }
    public void setPlataformasDisponibles(String plataformasDisponibles) { this.plataformasDisponibles = plataformasDisponibles; }
    public CategoriaJuego getCategoria() { return categoria; }
    public void setCategoria(CategoriaJuego categoria) { this.categoria = categoria; }
    public byte[] getImagenBytes() { return imagenBytes; }
    public void setImagenBytes(byte[] imagenBytes) { this.imagenBytes = imagenBytes; }
    public String getImagenContentType() { return imagenContentType; }
    public void setImagenContentType(String imagenContentType) { this.imagenContentType = imagenContentType; }
    public boolean isDestacado() { return destacado; }
    public void setDestacado(boolean destacado) { this.destacado = destacado; }
    public boolean isActivo() { return activo; }
    public void setActivo(boolean activo) { this.activo = activo; }
    public LocalDateTime getActualizadaEn() { return actualizadaEn; }
    public void setActualizadaEn(LocalDateTime actualizadaEn) { this.actualizadaEn = actualizadaEn; }
}
