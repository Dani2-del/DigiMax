package com.Servicio.Acceso.service;

import java.security.SecureRandom;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Locale;
import java.util.Optional;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import com.Servicio.Acceso.model.Usuario;
import com.Servicio.Acceso.repository.UsuarioRepository;

@Service
public class AccountService {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int VERIFICATION_MINUTES = 10;
    private static final int RECOVERY_MINUTES = 15;
    private static final int MAX_RECOVERY_ATTEMPTS = 5;
    private static final int RECOVERY_RESEND_SECONDS = 60;

    private final UsuarioRepository usuarios;
    private final PasswordEncoder passwordEncoder;
    private final EmailService emailService;

    public AccountService(
            UsuarioRepository usuarios,
            PasswordEncoder passwordEncoder,
            EmailService emailService) {
        this.usuarios = usuarios;
        this.passwordEncoder = passwordEncoder;
        this.emailService = emailService;
    }

    public RegistrationResult register(String name, String email, String password) {
        String normalizedEmail = normalizeEmail(email);
        if (!StringUtils.hasText(name) || !isValidEmail(normalizedEmail) || !isValidPassword(password)) {
            return RegistrationResult.INVALID_INPUT;
        }
        if (usuarios.findByCorreoIgnoreCase(normalizedEmail).isPresent()) {
            return RegistrationResult.EMAIL_IN_USE;
        }

        Usuario usuario = new Usuario(normalizedEmail, passwordEncoder.encode(password), name.trim());
        issueVerificationCode(usuario);
        usuarios.save(usuario);
        emailService.enviarCodigoVerificacion(normalizedEmail, usuario.getNombre(), usuario.getCodigoVerificacion());
        return RegistrationResult.CREATED;
    }

    public VerificationResult verifyAccount(String email, String code) {
        Optional<Usuario> optionalUsuario = usuarios.findByCorreoIgnoreCase(normalizeEmail(email));
        if (optionalUsuario.isEmpty()) {
            return VerificationResult.INVALID_CODE;
        }

        Usuario usuario = optionalUsuario.get();
        if (usuario.isVerificado() || !isCodeValid(code, usuario.getCodigoVerificacion(),
                usuario.getCodigoVerificacionExpira())) {
            return VerificationResult.INVALID_CODE;
        }

        usuario.setVerificado(true);
        usuario.setCodigoVerificacion(null);
        usuario.setCodigoVerificacionExpira(null);
        usuarios.save(usuario);
        return VerificationResult.VERIFIED;
    }

    public ResendResult resendVerificationCode(String currentEmail, String newEmail) {
        String normalizedEmail = normalizeEmail(newEmail);
        if (!isValidEmail(normalizedEmail)) {
            return ResendResult.INVALID_EMAIL;
        }

        Optional<Usuario> optionalUsuario = usuarios.findByCorreoIgnoreCase(normalizeEmail(currentEmail))
                .filter(usuario -> !usuario.isVerificado());
        if (optionalUsuario.isEmpty()) {
            return ResendResult.ACCOUNT_NOT_PENDING;
        }

        Usuario usuario = optionalUsuario.get();
        Optional<Usuario> accountAtNewEmail = usuarios.findByCorreoIgnoreCase(normalizedEmail);
        if (accountAtNewEmail.isPresent()
                && !accountAtNewEmail.get().getId().equals(usuario.getId())) {
            return ResendResult.EMAIL_IN_USE;
        }

        usuario.setCorreo(normalizedEmail);
        issueVerificationCode(usuario);
        usuarios.save(usuario);
        emailService.enviarCodigoVerificacion(normalizedEmail, usuario.getNombre(), usuario.getCodigoVerificacion());
        return ResendResult.SENT;
    }

    public void requestPasswordRecovery(String email) {
        usuarios.findByCorreoIgnoreCase(normalizeEmail(email)).ifPresent(usuario -> {
            LocalDateTime now = LocalDateTime.now();
            LocalDateTime lastRequest = usuario.getRecoveryRequestedAt();
            if (lastRequest != null && lastRequest.plusSeconds(RECOVERY_RESEND_SECONDS).isAfter(now)) {
                return;
            }
            String code = generateCode();
            usuario.setResetToken(passwordEncoder.encode(code));
            usuario.setTokenExpiry(now.plusMinutes(RECOVERY_MINUTES));
            usuario.setRecoveryAttempts(0);
            usuario.setRecoveryRequestedAt(now);
            usuarios.save(usuario);
            emailService.enviarCodigoRecuperacion(usuario.getCorreo(), usuario.getNombre(), code);
        });
    }

    public boolean verifyRecoveryCode(String email, String code) {
        Optional<Usuario> match = usuarios.findByCorreoIgnoreCase(normalizeEmail(email));
        if (match.isEmpty()) {
            return false;
        }
        Usuario usuario = match.get();
        if (usuario.getRecoveryAttempts() >= MAX_RECOVERY_ATTEMPTS) {
            return false;
        }
        if (!isRecoveryCodeValid(code, usuario.getResetToken(), usuario.getTokenExpiry())) {
            int attempts = usuario.getRecoveryAttempts() + 1;
            usuario.setRecoveryAttempts(attempts);
            if (attempts >= MAX_RECOVERY_ATTEMPTS) {
                usuario.setResetToken(null);
                usuario.setTokenExpiry(null);
            }
            usuarios.save(usuario);
            return false;
        }
        return true;
    }

    public boolean resetPassword(String email, String code, String newPassword) {
        if (!isValidPassword(newPassword)) {
            return false;
        }
        Optional<Usuario> optionalUsuario = usuarios.findByCorreoIgnoreCase(normalizeEmail(email))
                .filter(usuario -> usuario.getRecoveryAttempts() < MAX_RECOVERY_ATTEMPTS
                        && isRecoveryCodeValid(code, usuario.getResetToken(), usuario.getTokenExpiry()));
        if (optionalUsuario.isEmpty()) {
            return false;
        }

        Usuario usuario = optionalUsuario.get();
        usuario.setPasswordHash(passwordEncoder.encode(newPassword));
        usuario.setResetToken(null);
        usuario.setTokenExpiry(null);
        usuario.setRecoveryAttempts(0);
        usuarios.save(usuario);
        return true;
    }

    public PasswordChangeValidation validatePasswordChange(
            String email, String currentPassword, String newPassword) {
        Optional<Usuario> optionalUsuario = usuarios.findByCorreoIgnoreCase(normalizeEmail(email));
        if (optionalUsuario.isEmpty() || optionalUsuario.get().getPasswordHash() == null
                || !passwordEncoder.matches(currentPassword, optionalUsuario.get().getPasswordHash())) {
            return PasswordChangeValidation.INVALID_CURRENT_PASSWORD;
        }
        if (!isValidPassword(newPassword) || passwordEncoder.matches(newPassword,
                optionalUsuario.get().getPasswordHash())) {
            return PasswordChangeValidation.INVALID_NEW_PASSWORD;
        }
        return PasswordChangeValidation.READY;
    }

    public boolean changePasswordHash(String email, String passwordHash) {
        if (!StringUtils.hasText(passwordHash) || passwordHash.length() != 60
                || !passwordHash.startsWith("$2")) {
            return false;
        }
        Optional<Usuario> optionalUsuario = usuarios.findByCorreoIgnoreCase(normalizeEmail(email));
        if (optionalUsuario.isEmpty()) {
            return false;
        }
        Usuario usuario = optionalUsuario.get();
        usuario.setPasswordHash(passwordHash);
        usuarios.save(usuario);
        return true;
    }

    public ProfileUpdateResult validateNameUpdate(String email, String name) {
        if (!StringUtils.hasText(name)) {
            return ProfileUpdateResult.INVALID_INPUT;
        }
        Optional<Usuario> optionalUsuario = usuarios.findByCorreoIgnoreCase(normalizeEmail(email));
        if (optionalUsuario.isEmpty()) {
            return ProfileUpdateResult.ACCOUNT_NOT_FOUND;
        }
        return ProfileUpdateResult.READY;
    }

    public ProfileUpdateResult validateEmailChange(String email, String newEmail) {
        String normalizedEmail = normalizeEmail(newEmail);
        if (!isValidEmail(normalizedEmail)) {
            return ProfileUpdateResult.INVALID_INPUT;
        }
        Optional<Usuario> optionalUsuario = usuarios.findByCorreoIgnoreCase(normalizeEmail(email));
        if (optionalUsuario.isEmpty()) {
            return ProfileUpdateResult.ACCOUNT_NOT_FOUND;
        }
        Optional<Usuario> accountAtNewEmail = usuarios.findByCorreoIgnoreCase(normalizedEmail);
        if (accountAtNewEmail.isPresent()
                && !accountAtNewEmail.get().getId().equals(optionalUsuario.get().getId())) {
            return ProfileUpdateResult.EMAIL_IN_USE;
        }
        return ProfileUpdateResult.READY;
    }

    public boolean updateName(String currentEmail, String name) {
        if (validateNameUpdate(currentEmail, name) != ProfileUpdateResult.READY) {
            return false;
        }
        Usuario usuario = usuarios.findByCorreoIgnoreCase(normalizeEmail(currentEmail)).orElseThrow();
        usuario.setNombre(name.trim());
        usuarios.save(usuario);
        return true;
    }

    public Optional<Usuario> changeEmail(String currentEmail, String newEmail) {
        if (validateEmailChange(currentEmail, newEmail) != ProfileUpdateResult.READY) {
            return Optional.empty();
        }
        Usuario usuario = usuarios.findByCorreoIgnoreCase(normalizeEmail(currentEmail)).orElseThrow();
        usuario.setCorreo(normalizeEmail(newEmail));
        return Optional.of(usuarios.save(usuario));
    }

    private void issueVerificationCode(Usuario usuario) {
        usuario.setCodigoVerificacion(generateCode());
        usuario.setCodigoVerificacionExpira(LocalDateTime.now().plusMinutes(VERIFICATION_MINUTES));
        usuario.setVerificado(false);
    }

    private String generateCode() {
        return String.format("%06d", RANDOM.nextInt(1_000_000));
    }

    private boolean isCodeValid(String providedCode, String storedCode, LocalDateTime expiry) {
        return StringUtils.hasText(providedCode)
                && storedCode != null
                && storedCode.equals(providedCode)
                && expiry != null
                && expiry.isAfter(LocalDateTime.now());
    }

    private boolean isRecoveryCodeValid(String providedCode, String storedCode, LocalDateTime expiry) {
        if (!StringUtils.hasText(providedCode) || !StringUtils.hasText(storedCode)
                || expiry == null || !expiry.isAfter(LocalDateTime.now())) {
            return false;
        }
        if (storedCode.startsWith("$2")) {
            return passwordEncoder.matches(providedCode, storedCode);
        }
        return MessageDigest.isEqual(
                providedCode.getBytes(StandardCharsets.UTF_8), storedCode.getBytes(StandardCharsets.UTF_8));
    }

    private boolean isValidPassword(String password) {
        return password != null && password.length() >= 8;
    }

    private String normalizeEmail(String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    }

    private boolean isValidEmail(String email) {
        return email.matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$");
    }

    public enum RegistrationResult {
        CREATED,
        EMAIL_IN_USE,
        INVALID_INPUT
    }

    public enum VerificationResult {
        VERIFIED,
        INVALID_CODE
    }

    public enum ResendResult {
        SENT,
        INVALID_EMAIL,
        EMAIL_IN_USE,
        ACCOUNT_NOT_PENDING
    }

    public enum PasswordChangeValidation {
        READY,
        INVALID_CURRENT_PASSWORD,
        INVALID_NEW_PASSWORD
    }

    public enum ProfileUpdateResult {
        READY,
        INVALID_INPUT,
        EMAIL_IN_USE,
        ACCOUNT_NOT_FOUND
    }
}
