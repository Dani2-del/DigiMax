package com.Streaming.Streaming.model;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** Plan (mensual o anual) de una plataforma de streaming, con precio en pesos colombianos (IVA incluido). */
@Document(collection = "planes_streaming")
public class PlanStreaming {

    @Id
    private String id;

    private PlataformaStreaming plataforma;
    private String nombre;
    private String descripcion;
    private List<String> caracteristicas = new ArrayList<>();
    private BigDecimal precio;
    private boolean requiereVerificacion;
    private int duracionDias = 30;
    private boolean activo = true;
    private LocalDateTime actualizadoEn = LocalDateTime.now();

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public PlataformaStreaming getPlataforma() { return plataforma; }
    public void setPlataforma(PlataformaStreaming plataforma) { this.plataforma = plataforma; }

    public String getNombre() { return nombre; }
    public void setNombre(String nombre) { this.nombre = nombre; }

    public String getDescripcion() { return descripcion; }
    public void setDescripcion(String descripcion) { this.descripcion = descripcion; }

    public List<String> getCaracteristicas() { return caracteristicas; }
    public void setCaracteristicas(List<String> caracteristicas) {
        this.caracteristicas = caracteristicas == null ? new ArrayList<>() : new ArrayList<>(caracteristicas);
    }

    /** Planes de estudiantes: la plataforma exige verificar la condición de estudiante. */
    public boolean isRequiereVerificacion() { return requiereVerificacion; }
    public void setRequiereVerificacion(boolean requiereVerificacion) { this.requiereVerificacion = requiereVerificacion; }

    /** {@code true} si el plan se cobra por año en lugar de por mes. */
    public boolean isAnual() { return duracionDias >= 365; }

    public BigDecimal getPrecio() { return precio; }
    public void setPrecio(BigDecimal precio) { this.precio = precio; }

    public int getDuracionDias() { return duracionDias; }
    public void setDuracionDias(int duracionDias) { this.duracionDias = duracionDias; }

    public boolean isActivo() { return activo; }
    public void setActivo(boolean activo) { this.activo = activo; }

    public LocalDateTime getActualizadoEn() { return actualizadoEn; }
    public void setActualizadoEn(LocalDateTime actualizadoEn) { this.actualizadoEn = actualizadoEn; }
}
