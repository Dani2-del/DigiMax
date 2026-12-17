package com.Servicio.Billetera.service;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;

import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import com.Servicio.Billetera.model.BilleteraUniversal;
import com.Servicio.Billetera.model.EstadoTarjeta;
import com.Servicio.Billetera.model.VerificacionTransferencia;
import com.Servicio.Billetera.repository.VerificacionTransferenciaRepository;
import com.Servicio.Billetera.service.BilleteraService.DestinatarioDigitrans;

@Service
public class VerificacionTransferenciaService {

    public static final BigDecimal UMBRAL_CORREO = new BigDecimal("100000.00");
    private static final int DURACION_MINUTOS = 10;
    private static final int MAX_INTENTOS = 5;
    private static final int ESPERA_REENVIO_SEGUNDOS = 60;

    private final VerificacionTransferenciaRepository verificaciones;
    private final BilleteraService billeteraService;
    private final ServicioCorreoBilletera correo;
    private final SecureRandom random = new SecureRandom();

    public VerificacionTransferenciaService(
            VerificacionTransferenciaRepository verificaciones,
            BilleteraService billeteraService,
            ServicioCorreoBilletera correo) {
        this.verificaciones = verificaciones;
        this.billeteraService = billeteraService;
        this.correo = correo;
    }

    public VerificacionTransferencia solicitar(
            String usuarioId, String email, String nombre, String llave,
            String destinatarioId, BigDecimal monto, String operacionId, String concepto) {
        if (!StringUtils.hasText(usuarioId) || !StringUtils.hasText(email)
                || monto == null || monto.compareTo(UMBRAL_CORREO) <= 0) {
            throw new IllegalArgumentException("La confirmación por correo aplica a transferencias mayores de $100.000 COP.");
        }
        String operationKey = validarOperacion(operacionId);
        String llaveNormalizada = normalizarLlave(llave);
        String conceptoSeguro = concepto == null ? "" : concepto.trim();
        if (conceptoSeguro.length() > 120) {
            throw new IllegalArgumentException("El concepto no puede superar 120 caracteres.");
        }

        BilleteraUniversal remitente = billeteraService.obtener(usuarioId);
        if (!remitente.isActivadaPorUsuario() || remitente.getEstado() != EstadoTarjeta.ACTIVA) {
            throw new BilleteraService.WalletFrozenException();
        }
        if (remitente.getSaldo().compareTo(monto) < 0) {
            throw new SaldoInsuficienteException();
        }
        DestinatarioDigitrans destinatario = billeteraService.buscarDestinatarioDigitrans(llaveNormalizada);
        if (destinatario.usuarioId().equals(usuarioId)) {
            throw new IllegalArgumentException("No puedes enviarte dinero a tu propia Billetera.");
        }
        if (!destinatario.usuarioId().equals(destinatarioId)) {
            throw new IllegalArgumentException("La llave ya no corresponde al destinatario seleccionado. Busca de nuevo.");
        }

        LocalDateTime ahora = LocalDateTime.now();
        verificaciones.findById(usuarioId).filter(v -> !v.isConsumida())
                .filter(v -> v.getExpiraEn() != null && v.getExpiraEn().isAfter(ahora))
                .filter(v -> v.getSolicitadaEn() != null
                        && v.getSolicitadaEn().isAfter(ahora.minusSeconds(ESPERA_REENVIO_SEGUNDOS)))
                .ifPresent(v -> { throw new IllegalStateException("Ya enviamos un código hace poco. Espera un minuto antes de solicitar otro."); });

        VerificacionTransferencia verificacion = verificaciones.findById(usuarioId)
                .orElseGet(VerificacionTransferencia::new);
        String codigo = String.format("%06d", random.nextInt(1_000_000));
        byte[] saltBytes = new byte[16];
        random.nextBytes(saltBytes);
        String salt = Base64.getEncoder().encodeToString(saltBytes);
        verificacion.setUsuarioId(usuarioId);
        verificacion.setOperacionId(operationKey);
        verificacion.setCorreo(email.trim());
        verificacion.setNombre(nombre);
        verificacion.setLlaveDestinatario(llaveNormalizada);
        verificacion.setDestinatarioId(destinatarioId);
        verificacion.setMonto(monto);
        verificacion.setConcepto(conceptoSeguro);
        verificacion.setSalt(salt);
        verificacion.setCodigoHash(hash(usuarioId, operationKey, salt, codigo));
        verificacion.setSolicitadaEn(ahora);
        verificacion.setExpiraEn(ahora.plusMinutes(DURACION_MINUTOS));
        verificacion.setIntentosFallidos(0);
        verificacion.setConsumida(false);
        verificacion = verificaciones.save(verificacion);
        try {
            correo.enviarCodigoTransferencia(email.trim(), nombre, llaveNormalizada, monto,
                    conceptoSeguro, codigo);
        } catch (MailDeliveryException exception) {
            verificacion.setConsumida(true);
            verificaciones.save(verificacion);
            throw exception;
        }
        return verificacion;
    }

    public VerificacionTransferencia confirmar(String usuarioId, String operacionId, String codigo) {
        VerificacionTransferencia verificacion = verificaciones.findById(usuarioId)
                .filter(v -> validarOperacion(operacionId).equals(v.getOperacionId()))
                .orElseThrow(() -> new IllegalArgumentException("No hay una confirmación pendiente para esta transferencia."));
        LocalDateTime ahora = LocalDateTime.now();
        if (verificacion.isConsumida()) {
            throw new IllegalArgumentException("Este código ya fue utilizado. Inicia nuevamente la transferencia si aún está pendiente.");
        }
        if (verificacion.getExpiraEn() == null || !verificacion.getExpiraEn().isAfter(ahora)) {
            verificacion.setConsumida(true);
            verificaciones.save(verificacion);
            throw new IllegalArgumentException("El código venció. Inicia nuevamente la transferencia para recibir otro.");
        }
        if (verificacion.getIntentosFallidos() >= MAX_INTENTOS) {
            verificacion.setConsumida(true);
            verificaciones.save(verificacion);
            throw new IllegalArgumentException("Se agotaron los intentos. Inicia nuevamente la transferencia.");
        }
        String expected = hash(usuarioId, verificacion.getOperacionId(), verificacion.getSalt(), codigo);
        if (codigo == null || !codigo.matches("\\d{6}") || !MessageDigest.isEqual(
                verificacion.getCodigoHash().getBytes(StandardCharsets.US_ASCII),
                expected.getBytes(StandardCharsets.US_ASCII))) {
            verificacion.setIntentosFallidos(verificacion.getIntentosFallidos() + 1);
            if (verificacion.getIntentosFallidos() >= MAX_INTENTOS) verificacion.setConsumida(true);
            verificaciones.save(verificacion);
            throw new IllegalArgumentException(verificacion.isConsumida()
                    ? "Se agotaron los intentos. Inicia nuevamente la transferencia."
                    : "El código no es correcto. Revisa el correo e inténtalo de nuevo.");
        }
        verificacion.setConsumida(true);
        try {
            return verificaciones.save(verificacion);
        } catch (OptimisticLockingFailureException exception) {
            throw new IllegalArgumentException("El código ya se utilizó. Revisa el estado de la transferencia.");
        }
    }

    public Optional<VerificacionTransferencia> pendiente(String usuarioId) {
        LocalDateTime ahora = LocalDateTime.now();
        return verificaciones.findById(usuarioId)
                .filter(v -> !v.isConsumida())
                .filter(v -> v.getExpiraEn() != null && v.getExpiraEn().isAfter(ahora));
    }

    private static String normalizarLlave(String value) {
        if (value == null) throw new IllegalArgumentException("Escribe la llave Digitrans del destinatario.");
        String key = value.trim().replaceFirst("^@", "").toLowerCase(java.util.Locale.ROOT);
        if (!key.matches("^[a-z0-9][a-z0-9._]{3,19}$")) {
            throw new IllegalArgumentException("La llave Digitrans no tiene un formato válido.");
        }
        return key;
    }

    private static String validarOperacion(String value) {
        try {
            String canonical = UUID.fromString(value).toString();
            if (!canonical.equalsIgnoreCase(value)) throw new IllegalArgumentException();
            return canonical;
        } catch (RuntimeException exception) {
            throw new IllegalArgumentException("El identificador de transferencia no es válido.");
        }
    }

    private static String hash(String usuarioId, String operacionId, String salt, String codigo) {
        if (codigo == null) codigo = "";
        try {
            byte[] result = MessageDigest.getInstance("SHA-256").digest(
                    (usuarioId + ":" + operacionId + ":" + salt + ":" + codigo)
                            .getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(result);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("No está disponible SHA-256 para confirmar la transferencia.", exception);
        }
    }
}
