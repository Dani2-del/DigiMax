package com.Servicio.Acceso.model;

import java.time.Instant;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

@Document(collection = "sesiones_usuario")
@CompoundIndex(name = "usuario_sesion_activa_idx", def = "{'usuarioId': 1, 'revocadaEn': 1, 'expiraEn': 1}")
@CompoundIndex(name = "usuario_sesion_reciente_idx", def = "{'usuarioId': 1, 'revocadaEn': 1, 'creadaEn': -1}")
public class UserSession {

    @Id
    private String id;

    @Indexed
    private String usuarioId;

    private String userAgent;
    private Instant creadaEn;
    private Instant ultimaActividadEn;

    @Indexed(expireAfter = "0s")
    private Instant expiraEn;

    private Instant revocadaEn;

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getUsuarioId() { return usuarioId; }
    public void setUsuarioId(String usuarioId) { this.usuarioId = usuarioId; }
    public String getUserAgent() { return userAgent; }
    public void setUserAgent(String userAgent) { this.userAgent = userAgent; }
    public Instant getCreadaEn() { return creadaEn; }
    public void setCreadaEn(Instant creadaEn) { this.creadaEn = creadaEn; }
    public Instant getUltimaActividadEn() { return ultimaActividadEn; }
    public void setUltimaActividadEn(Instant ultimaActividadEn) { this.ultimaActividadEn = ultimaActividadEn; }
    public Instant getExpiraEn() { return expiraEn; }
    public void setExpiraEn(Instant expiraEn) { this.expiraEn = expiraEn; }
    public Instant getRevocadaEn() { return revocadaEn; }
    public void setRevocadaEn(Instant revocadaEn) { this.revocadaEn = revocadaEn; }
}
