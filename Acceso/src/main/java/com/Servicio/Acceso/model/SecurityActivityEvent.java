package com.Servicio.Acceso.model;

import java.time.Instant;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

@Document(collection = "actividad_seguridad")
@CompoundIndex(name = "seguridad_usuario_fecha_idx", def = "{'usuarioId': 1, 'ocurrioEn': -1}")
@CompoundIndex(name = "seguridad_email_outbox_idx", def = "{'emailNotificationStatus': 1, 'emailNotificationNextAttemptAt': 1, 'emailNotificationLeaseUntil': 1, 'ocurrioEn': 1}")
public class SecurityActivityEvent {

    @Id
    private String id;
    private String usuarioId;
    private String tipo;
    private String descripcion;
    @Indexed(expireAfter = "365d")
    private Instant ocurrioEn;
    private String emailNotificationStatus;
    private int emailNotificationAttempts;
    private Instant emailNotificationNextAttemptAt;
    private Instant emailNotificationLeaseUntil;
    private String emailNotificationLeaseId;
    private Instant emailNotificationSentAt;
    private String emailNotificationLastError;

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
    public String getEmailNotificationStatus() { return emailNotificationStatus; }
    public void setEmailNotificationStatus(String value) { this.emailNotificationStatus = value; }
    public int getEmailNotificationAttempts() { return emailNotificationAttempts; }
    public void setEmailNotificationAttempts(int value) { this.emailNotificationAttempts = value; }
    public Instant getEmailNotificationNextAttemptAt() { return emailNotificationNextAttemptAt; }
    public void setEmailNotificationNextAttemptAt(Instant value) { this.emailNotificationNextAttemptAt = value; }
    public Instant getEmailNotificationLeaseUntil() { return emailNotificationLeaseUntil; }
    public void setEmailNotificationLeaseUntil(Instant value) { this.emailNotificationLeaseUntil = value; }
    public String getEmailNotificationLeaseId() { return emailNotificationLeaseId; }
    public void setEmailNotificationLeaseId(String value) { this.emailNotificationLeaseId = value; }
    public Instant getEmailNotificationSentAt() { return emailNotificationSentAt; }
    public void setEmailNotificationSentAt(Instant value) { this.emailNotificationSentAt = value; }
    public String getEmailNotificationLastError() { return emailNotificationLastError; }
    public void setEmailNotificationLastError(String value) { this.emailNotificationLastError = value; }
}
