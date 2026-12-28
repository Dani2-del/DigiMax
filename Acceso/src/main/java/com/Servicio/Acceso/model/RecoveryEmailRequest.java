package com.Servicio.Acceso.model;

import java.time.Instant;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;

@Document(collection = "solicitudes_correo_recuperacion")
public class RecoveryEmailRequest {

    @Id
    private String id;

    @Indexed
    @Field("solicitante_id")
    private String requesterUserId;

    @Field("solicitante_nombre")
    private String requesterName;

    @Field("solicitante_correo")
    private String requesterEmail;

    @Field("correo_recuperacion")
    private String recoveryEmail;

    @Field("titular_id")
    private String recipientUserId;

    @Field("requiere_consentimiento")
    private boolean consentRequired;

    @Field("consentimiento_aprobado")
    private boolean consentApproved;

    @Field("consentimiento_rechazado")
    private boolean consentRejected;

    @Field("correo_verificado")
    private boolean emailVerified;

    @Field("codigo_hash")
    private String verificationCodeHash;

    @Field("codigo_expira")
    private Instant verificationExpiresAt;

    @Indexed(expireAfter = "0s")
    @Field("solicitud_expira")
    private Instant requestExpiresAt;

    @Field("creado_en")
    private Instant createdAt;

    @Field("ultimo_codigo_enviado")
    private Instant lastCodeSentAt;

    @Field("intentos_verificacion")
    private int verificationAttempts;

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getRequesterUserId() { return requesterUserId; }
    public void setRequesterUserId(String requesterUserId) { this.requesterUserId = requesterUserId; }
    public String getRequesterName() { return requesterName; }
    public void setRequesterName(String requesterName) { this.requesterName = requesterName; }
    public String getRequesterEmail() { return requesterEmail; }
    public void setRequesterEmail(String requesterEmail) { this.requesterEmail = requesterEmail; }
    public String getRecoveryEmail() { return recoveryEmail; }
    public void setRecoveryEmail(String recoveryEmail) { this.recoveryEmail = recoveryEmail; }
    public String getRecipientUserId() { return recipientUserId; }
    public void setRecipientUserId(String recipientUserId) { this.recipientUserId = recipientUserId; }
    public boolean isConsentRequired() { return consentRequired; }
    public void setConsentRequired(boolean consentRequired) { this.consentRequired = consentRequired; }
    public boolean isConsentApproved() { return consentApproved; }
    public void setConsentApproved(boolean consentApproved) { this.consentApproved = consentApproved; }
    public boolean isConsentRejected() { return consentRejected; }
    public void setConsentRejected(boolean consentRejected) { this.consentRejected = consentRejected; }
    public boolean isEmailVerified() { return emailVerified; }
    public void setEmailVerified(boolean emailVerified) { this.emailVerified = emailVerified; }
    public String getVerificationCodeHash() { return verificationCodeHash; }
    public void setVerificationCodeHash(String verificationCodeHash) {
        this.verificationCodeHash = verificationCodeHash;
    }
    public Instant getVerificationExpiresAt() { return verificationExpiresAt; }
    public void setVerificationExpiresAt(Instant verificationExpiresAt) {
        this.verificationExpiresAt = verificationExpiresAt;
    }
    public Instant getRequestExpiresAt() { return requestExpiresAt; }
    public void setRequestExpiresAt(Instant requestExpiresAt) { this.requestExpiresAt = requestExpiresAt; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public Instant getLastCodeSentAt() { return lastCodeSentAt; }
    public void setLastCodeSentAt(Instant lastCodeSentAt) { this.lastCodeSentAt = lastCodeSentAt; }
    public int getVerificationAttempts() { return verificationAttempts; }
    public void setVerificationAttempts(int verificationAttempts) { this.verificationAttempts = verificationAttempts; }
}
