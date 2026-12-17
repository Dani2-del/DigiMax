package com.Servicio.Billetera.model;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.Version;
import org.springframework.data.mongodb.core.mapping.Document;

@Document(collection = "verificaciones_transferencia")
public class VerificacionTransferencia {

    @Id
    private String usuarioId;
    private String operacionId;
    private String correo;
    private String nombre;
    private String llaveDestinatario;
    private String destinatarioId;
    private BigDecimal monto;
    private String concepto;
    private String codigoHash;
    private String salt;
    private LocalDateTime solicitadaEn;
    private LocalDateTime expiraEn;
    private int intentosFallidos;
    private boolean consumida;

    @Version
    private Long version;

    public String getUsuarioId() { return usuarioId; }
    public void setUsuarioId(String usuarioId) { this.usuarioId = usuarioId; }
    public String getOperacionId() { return operacionId; }
    public void setOperacionId(String operacionId) { this.operacionId = operacionId; }
    public String getCorreo() { return correo; }
    public void setCorreo(String correo) { this.correo = correo; }
    public String getNombre() { return nombre; }
    public void setNombre(String nombre) { this.nombre = nombre; }
    public String getLlaveDestinatario() { return llaveDestinatario; }
    public void setLlaveDestinatario(String llaveDestinatario) { this.llaveDestinatario = llaveDestinatario; }
    public String getDestinatarioId() { return destinatarioId; }
    public void setDestinatarioId(String destinatarioId) { this.destinatarioId = destinatarioId; }
    public BigDecimal getMonto() { return monto; }
    public void setMonto(BigDecimal monto) { this.monto = monto; }
    public String getConcepto() { return concepto; }
    public void setConcepto(String concepto) { this.concepto = concepto; }
    public String getCodigoHash() { return codigoHash; }
    public void setCodigoHash(String codigoHash) { this.codigoHash = codigoHash; }
    public String getSalt() { return salt; }
    public void setSalt(String salt) { this.salt = salt; }
    public LocalDateTime getSolicitadaEn() { return solicitadaEn; }
    public void setSolicitadaEn(LocalDateTime solicitadaEn) { this.solicitadaEn = solicitadaEn; }
    public LocalDateTime getExpiraEn() { return expiraEn; }
    public void setExpiraEn(LocalDateTime expiraEn) { this.expiraEn = expiraEn; }
    public int getIntentosFallidos() { return intentosFallidos; }
    public void setIntentosFallidos(int intentosFallidos) { this.intentosFallidos = intentosFallidos; }
    public boolean isConsumida() { return consumida; }
    public void setConsumida(boolean consumida) { this.consumida = consumida; }
    public Long getVersion() { return version; }
    public void setVersion(Long version) { this.version = version; }
}
