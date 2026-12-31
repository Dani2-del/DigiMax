package com.Servicio.Acceso.model;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Document(collection = "usuarios")
public class Usuario {

    public static final String ROLE_USER = "ROLE_USER";
    public static final String ROLE_ADMIN = "ROLE_ADMIN";
    public static final String ROLE_MODERATOR = "ROLE_MODERATOR";
    public static final String ROLE_CONDUCTOR = "ROLE_CONDUCTOR";

    @Id
    private String id;

    @Field("correo")
    @Indexed(unique = true)
    private String correo;

    @Field("password_hash")
    private String passwordHash;

    @Field("google_linked")
    private boolean googleLinked;

    @Field("mfa_enabled")
    private boolean mfaEnabled;

    @Field("mfa_secret_encrypted")
    private String mfaSecretEncrypted;

    @Field("mfa_pending_secret_encrypted")
    private String mfaPendingSecretEncrypted;

    @Field("mfa_pending_expires_at")
    private LocalDateTime mfaPendingExpiresAt;

    @Field("mfa_recovery_code_hashes")
    private List<String> mfaRecoveryCodeHashes = new ArrayList<>();

    @Field("mfa_failed_attempts")
    private int mfaFailedAttempts;

    @Field("mfa_locked_until")
    private LocalDateTime mfaLockedUntil;

    @Field("nombre")
    private String nombre;

    @Field("telefono")
    private String telefono;

    @Field("avatar_data")
    private String avatarData;

    @Field("notificaciones_correo")
    private boolean notificacionesCorreo = true;

    @Field("fecha_registro")
    private LocalDateTime fechaRegistro;

    @Field("role")
    @Indexed
    private String role = ROLE_USER;

    @Field("servicio_asignado")
    private String servicioAsignado;

    @Field("activo")
    private boolean activo = true;

    @Field("codigo_verificacion")
    private String codigoVerificacion;

    @Field("codigo_verificacion_expira")
    private LocalDateTime codigoVerificacionExpira;

    @Field("verificado")
    private boolean verificado = false;

    @Field("reset_token")
    private String resetToken;

    @Field("token_expiry")
    private LocalDateTime tokenExpiry;

    @Field("recovery_attempts")
    private int recoveryAttempts;

    @Field("recovery_requested_at")
    private LocalDateTime recoveryRequestedAt;

    public Usuario() {
    }

    public Usuario(String correo, String passwordHash, String nombre) {
        this.correo = correo;
        this.passwordHash = passwordHash;
        this.nombre = nombre;
        this.fechaRegistro = LocalDateTime.now();
        this.role = ROLE_USER;
        this.activo = true;
        this.verificado = false;
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public String getCorreo() { return correo; }
    public void setCorreo(String correo) { this.correo = correo; }

    public String getPasswordHash() { return passwordHash; }
    public void setPasswordHash(String passwordHash) { this.passwordHash = passwordHash; }
    public boolean isGoogleLinked() { return googleLinked; }
    public void setGoogleLinked(boolean googleLinked) { this.googleLinked = googleLinked; }
    public boolean isMfaEnabled() { return mfaEnabled; }
    public void setMfaEnabled(boolean mfaEnabled) { this.mfaEnabled = mfaEnabled; }
    public String getMfaSecretEncrypted() { return mfaSecretEncrypted; }
    public void setMfaSecretEncrypted(String value) { this.mfaSecretEncrypted = value; }
    public String getMfaPendingSecretEncrypted() { return mfaPendingSecretEncrypted; }
    public void setMfaPendingSecretEncrypted(String value) { this.mfaPendingSecretEncrypted = value; }
    public LocalDateTime getMfaPendingExpiresAt() { return mfaPendingExpiresAt; }
    public void setMfaPendingExpiresAt(LocalDateTime value) { this.mfaPendingExpiresAt = value; }
    public List<String> getMfaRecoveryCodeHashes() { return mfaRecoveryCodeHashes; }
    public void setMfaRecoveryCodeHashes(List<String> value) {
        this.mfaRecoveryCodeHashes = value == null ? new ArrayList<>() : new ArrayList<>(value);
    }
    public int getMfaFailedAttempts() { return mfaFailedAttempts; }
    public void setMfaFailedAttempts(int value) { this.mfaFailedAttempts = value; }
    public LocalDateTime getMfaLockedUntil() { return mfaLockedUntil; }
    public void setMfaLockedUntil(LocalDateTime value) { this.mfaLockedUntil = value; }

    public String getNombre() { return nombre; }
    public void setNombre(String nombre) { this.nombre = nombre; }

    public String getTelefono() { return telefono; }
    public void setTelefono(String telefono) { this.telefono = telefono; }

    public String getAvatarData() { return avatarData; }
    public void setAvatarData(String avatarData) { this.avatarData = avatarData; }

    public boolean isNotificacionesCorreo() { return notificacionesCorreo; }
    public void setNotificacionesCorreo(boolean notificacionesCorreo) { this.notificacionesCorreo = notificacionesCorreo; }

    public LocalDateTime getFechaRegistro() { return fechaRegistro; }
    public void setFechaRegistro(LocalDateTime fechaRegistro) { this.fechaRegistro = fechaRegistro; }

    public String getRole() { return role; }
    public void setRole(String role) { this.role = role; }

    public String getServicioAsignado() { return servicioAsignado; }
    public void setServicioAsignado(String servicioAsignado) { this.servicioAsignado = servicioAsignado; }

    public boolean isActivo() { return activo; }
    public void setActivo(boolean activo) { this.activo = activo; }

    public String getCodigoVerificacion() { return codigoVerificacion; }
    public void setCodigoVerificacion(String codigoVerificacion) { this.codigoVerificacion = codigoVerificacion; }

    public LocalDateTime getCodigoVerificacionExpira() { return codigoVerificacionExpira; }
    public void setCodigoVerificacionExpira(LocalDateTime codigoVerificacionExpira) {
        this.codigoVerificacionExpira = codigoVerificacionExpira;
    }

    public boolean isVerificado() { return verificado; }
    public void setVerificado(boolean verificado) { this.verificado = verificado; }

    public String getResetToken() { return resetToken; }
    public void setResetToken(String resetToken) { this.resetToken = resetToken; }

    public LocalDateTime getTokenExpiry() { return tokenExpiry; }
    public void setTokenExpiry(LocalDateTime tokenExpiry) { this.tokenExpiry = tokenExpiry; }

    public int getRecoveryAttempts() { return recoveryAttempts; }
    public void setRecoveryAttempts(int recoveryAttempts) { this.recoveryAttempts = recoveryAttempts; }

    public LocalDateTime getRecoveryRequestedAt() { return recoveryRequestedAt; }
    public void setRecoveryRequestedAt(LocalDateTime recoveryRequestedAt) {
        this.recoveryRequestedAt = recoveryRequestedAt;
    }

}
