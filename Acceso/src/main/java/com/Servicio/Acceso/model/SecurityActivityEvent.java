package com.Servicio.Acceso.model;

import java.time.Instant;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

@Document(collection = "actividad_seguridad")
@CompoundIndex(name = "seguridad_usuario_fecha_idx", def = "{'usuarioId': 1, 'ocurrioEn': -1}")
public class SecurityActivityEvent {

    @Id
    private String id;
    private String usuarioId;
    private String tipo;
    private String descripcion;
    @Indexed(expireAfter = "365d")
    private Instant ocurrioEn;

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getUsuarioId() { return usuarioId; }
    public void setUsuarioId(String usuarioId) { this.usuarioId = usuarioId; }
    public String getTipo() { return tipo; }
    public void setTipo(String tipo) { this.tipo = tipo; }
    public String getDescripcion() { return descripcion; }
    public void setDescripcion(String descripcion) { this.descripcion = descripcion; }
    public Instant getOcurrioEn() { return ocurrioEn; }
    public void setOcurrioEn(Instant ocurrioEn) { this.ocurrioEn = ocurrioEn; }
}
