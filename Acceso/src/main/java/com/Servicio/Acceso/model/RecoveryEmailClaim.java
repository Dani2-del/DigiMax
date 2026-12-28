package com.Servicio.Acceso.model;

import java.time.Instant;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;

@Document(collection = "correos_recuperacion")
public class RecoveryEmailClaim {

    @Id
    private String email;

    @Indexed(unique = true)
    @Field("usuario_id")
    private String usuarioId;

    @Field("vinculado_en")
    private Instant linkedAt;

    public String getEmail() { return email; }
    public void setEmail(String email) { this.email = email; }
    public String getUsuarioId() { return usuarioId; }
    public void setUsuarioId(String usuarioId) { this.usuarioId = usuarioId; }
    public Instant getLinkedAt() { return linkedAt; }
    public void setLinkedAt(Instant linkedAt) { this.linkedAt = linkedAt; }
}
