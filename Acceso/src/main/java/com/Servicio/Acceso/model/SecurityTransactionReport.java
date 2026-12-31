package com.Servicio.Acceso.model;

import java.time.Instant;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

@Document(collection = "reportes_transacciones_seguridad")
@CompoundIndex(name = "reporte_seg_usuario_fecha_idx", def = "{'usuarioId': 1, 'createdAt': -1}")
@CompoundIndex(name = "reporte_seg_estado_fecha_idx", def = "{'estado': 1, 'createdAt': -1}")
public class SecurityTransactionReport {

    public static final String OPEN = "ABIERTO";
    public static final String IN_REVIEW = "EN_REVISION";
    public static final String RESOLVED = "RESUELTO";
    public static final String REJECTED = "DESCARTADO";

    @Id
    private String id;
    @Indexed
    private String usuarioId;
    private String correo;
    private String nombreUsuario;
    private String servicio;
    private String operacionId;
    private String motivo;
    private String detalle;
    private String imagenData;
    private String estado = OPEN;
    private String notaRevision;
    private Instant createdAt = Instant.now();
    private Instant updatedAt = Instant.now();

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getUsuarioId() { return usuarioId; }
    public void setUsuarioId(String usuarioId) { this.usuarioId = usuarioId; }
    public String getCorreo() { return correo; }
    public void setCorreo(String correo) { this.correo = correo; }
    public String getNombreUsuario() { return nombreUsuario; }
    public void setNombreUsuario(String nombreUsuario) { this.nombreUsuario = nombreUsuario; }
    public String getServicio() { return servicio; }
    public void setServicio(String servicio) { this.servicio = servicio; }
    public String getOperacionId() { return operacionId; }
    public void setOperacionId(String operacionId) { this.operacionId = operacionId; }
    public String getMotivo() { return motivo; }
    public void setMotivo(String motivo) { this.motivo = motivo; }
    public String getDetalle() { return detalle; }
    public void setDetalle(String detalle) { this.detalle = detalle; }
    public String getImagenData() { return imagenData; }
    public void setImagenData(String imagenData) { this.imagenData = imagenData; }
    public String getEstado() { return estado; }
    public void setEstado(String estado) { this.estado = estado; }
    public String getNotaRevision() { return notaRevision; }
    public void setNotaRevision(String notaRevision) { this.notaRevision = notaRevision; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}
