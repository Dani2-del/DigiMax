package com.Servicio.Acceso.service;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.Servicio.Acceso.model.Usuario;
import com.Servicio.Acceso.repository.UsuarioRepository;

@Service
public class TotpService {

    private static final String BASE32 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
    private static final SecureRandom RANDOM = new SecureRandom();
    private final UsuarioRepository users;
    private final byte[] encryptionKey;

    public TotpService(UsuarioRepository users, @Value("${app.mfa.encryption-key}") String keyMaterial) {
        try {
            this.users = users;
            this.encryptionKey = MessageDigest.getInstance("SHA-256")
                    .digest(("digitrans-mfa:" + keyMaterial).getBytes(StandardCharsets.UTF_8));
        } catch (Exception exception) {
            throw new IllegalStateException("No se pudo preparar el cifrado MFA.", exception);
        }
    }

    public Setup startSetup(String email) {
        Usuario user = user(email);
        if (user.isMfaEnabled()) throw new IllegalStateException("El segundo factor ya está activo.");
        String secret = encodeBase32(randomBytes(20));
        user.setMfaPendingSecretEncrypted(encrypt(secret));
        user.setMfaPendingExpiresAt(LocalDateTime.now(ZoneOffset.UTC).plusMinutes(10));
        users.save(user);
        String label = java.net.URLEncoder.encode("Digitrans:" + user.getCorreo(), StandardCharsets.UTF_8);
        String issuer = java.net.URLEncoder.encode("Digitrans", StandardCharsets.UTF_8);
        return new Setup(secret, "otpauth://totp/" + label + "?secret=" + secret
                + "&issuer=" + issuer + "&algorithm=SHA1&digits=6&period=30");
    }

    public Optional<List<String>> confirmSetup(String email, String code) {
        Usuario user = user(email);
        if (isLocked(user)) return Optional.empty();
        if (user.getMfaPendingSecretEncrypted() == null || user.getMfaPendingExpiresAt() == null
                || user.getMfaPendingExpiresAt().isBefore(LocalDateTime.now(ZoneOffset.UTC))) {
            clearPending(user);
            users.save(user);
            return Optional.empty();
        }
        String secret = decrypt(user.getMfaPendingSecretEncrypted());
        if (!verifyTotp(secret, code, Instant.now().getEpochSecond())) {
            recordFailure(user);
            users.save(user);
            return Optional.empty();
        }
        List<String> recoveryCodes = new ArrayList<>();
        List<String> hashes = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            String recovery = randomRecoveryCode();
            recoveryCodes.add(recovery);
            hashes.add(hash(recovery));
        }
        user.setMfaEnabled(true);
        user.setMfaSecretEncrypted(encrypt(secret));
        user.setMfaRecoveryCodeHashes(hashes);
        user.setMfaFailedAttempts(0);
        user.setMfaLockedUntil(null);
        clearPending(user);
        users.save(user);
        return Optional.of(recoveryCodes);
    }

    public boolean disable(String email, String code) {
        Usuario user = user(email);
        if (!user.isMfaEnabled() || isLocked(user)) return false;
        if (!verifyAndConsume(user, code)) {
            recordFailure(user);
            users.save(user);
            return false;
        }
        user.setMfaEnabled(false);
        user.setMfaSecretEncrypted(null);
        user.setMfaRecoveryCodeHashes(List.of());
        user.setMfaFailedAttempts(0);
        user.setMfaLockedUntil(null);
        users.save(user);
        return true;
    }

    public boolean verifyLoginCode(String email, String code) {
        Usuario user = users.findByCorreoIgnoreCase(email).orElse(null);
        if (user == null || !user.isMfaEnabled()) return false;
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        if (isLocked(user)) return false;
        boolean valid = verifyAndConsume(user, code);
        if (valid) {
            user.setMfaFailedAttempts(0);
            user.setMfaLockedUntil(null);
        } else {
            recordFailure(user);
        }
        users.save(user);
        return valid;
    }

    private static boolean isLocked(Usuario user) {
        return user.getMfaLockedUntil() != null
                && user.getMfaLockedUntil().isAfter(LocalDateTime.now(ZoneOffset.UTC));
    }

    private static void recordFailure(Usuario user) {
        int attempts = user.getMfaFailedAttempts() + 1;
        user.setMfaFailedAttempts(attempts);
        if (attempts >= 5) {
            user.setMfaFailedAttempts(0);
            user.setMfaLockedUntil(LocalDateTime.now(ZoneOffset.UTC).plusMinutes(5));
        }
    }

    private boolean verifyAndConsume(Usuario user, String code) {
        if (code == null) return false;
        String normalized = code.replaceAll("[^A-Za-z0-9]", "").toUpperCase(Locale.ROOT);
        try {
            if (user.getMfaSecretEncrypted() != null
                    && verifyTotp(decrypt(user.getMfaSecretEncrypted()), normalized, Instant.now().getEpochSecond())) {
                return true;
            }
        } catch (RuntimeException ignored) { }
        String candidate = hash(normalized);
        List<String> codes = new ArrayList<>(user.getMfaRecoveryCodeHashes());
        for (int i = 0; i < codes.size(); i++) {
            if (MessageDigest.isEqual(codes.get(i).getBytes(StandardCharsets.US_ASCII),
                    candidate.getBytes(StandardCharsets.US_ASCII))) {
                codes.remove(i);
                user.setMfaRecoveryCodeHashes(codes);
                return true;
            }
        }
        return false;
    }

    private static boolean verifyTotp(String secret, String supplied, long epochSeconds) {
        if (supplied == null || !supplied.matches("[0-9]{6}")) return false;
        byte[] key = decodeBase32(secret);
        long counter = epochSeconds / 30;
        for (long offset = -1; offset <= 1; offset++) {
            String candidate = totp(key, counter + offset);
            if (MessageDigest.isEqual(candidate.getBytes(StandardCharsets.US_ASCII),
                    supplied.getBytes(StandardCharsets.US_ASCII))) return true;
        }
        return false;
    }

    private static String totp(byte[] key, long counter) {
        try {
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(key, "HmacSHA1"));
            byte[] hash = mac.doFinal(ByteBuffer.allocate(8).putLong(counter).array());
            int offset = hash[hash.length - 1] & 0x0f;
            int binary = ((hash[offset] & 0x7f) << 24) | ((hash[offset + 1] & 0xff) << 16)
                    | ((hash[offset + 2] & 0xff) << 8) | (hash[offset + 3] & 0xff);
            return String.format(Locale.ROOT, "%06d", binary % 1_000_000);
        } catch (Exception exception) {
            throw new IllegalStateException("No se pudo validar el código MFA.", exception);
        }
    }

    private String encrypt(String value) {
        try {
            byte[] iv = randomBytes(12);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(encryptionKey, "AES"), new GCMParameterSpec(128, iv));
            byte[] encrypted = cipher.doFinal(value.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(ByteBuffer.allocate(iv.length + encrypted.length)
                    .put(iv).put(encrypted).array());
        } catch (Exception exception) {
            throw new IllegalStateException("No se pudo cifrar el secreto MFA.", exception);
        }
    }

    private String decrypt(String value) {
        try {
            byte[] payload = Base64.getDecoder().decode(value);
            byte[] iv = java.util.Arrays.copyOfRange(payload, 0, 12);
            byte[] encrypted = java.util.Arrays.copyOfRange(payload, 12, payload.length);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(encryptionKey, "AES"), new GCMParameterSpec(128, iv));
            return new String(cipher.doFinal(encrypted), StandardCharsets.UTF_8);
        } catch (Exception exception) {
            throw new IllegalStateException("No se pudo descifrar el secreto MFA.", exception);
        }
    }

    private static byte[] decodeBase32(String value) {
        String normalized = value.replace("=", "").toUpperCase(Locale.ROOT);
        ByteBuffer output = ByteBuffer.allocate(normalized.length() * 5 / 8);
        int buffer = 0, bits = 0;
        for (char c : normalized.toCharArray()) {
            int digit = BASE32.indexOf(c);
            if (digit < 0) throw new IllegalArgumentException("Secreto Base32 inválido.");
            buffer = (buffer << 5) | digit;
            bits += 5;
            if (bits >= 8) { output.put((byte) (buffer >> (bits - 8))); bits -= 8; }
        }
        return java.util.Arrays.copyOf(output.array(), output.position());
    }

    private static String encodeBase32(byte[] bytes) {
        StringBuilder out = new StringBuilder();
        int buffer = 0, bits = 0;
        for (byte value : bytes) {
            buffer = (buffer << 8) | (value & 0xff);
            bits += 8;
            while (bits >= 5) { out.append(BASE32.charAt((buffer >> (bits - 5)) & 31)); bits -= 5; }
        }
        if (bits > 0) out.append(BASE32.charAt((buffer << (5 - bits)) & 31));
        return out.toString();
    }

    private static String randomRecoveryCode() { return encodeBase32(randomBytes(7)).substring(0, 10); }
    private static String hash(String code) {
        try { return java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(code.getBytes(StandardCharsets.UTF_8))); }
        catch (Exception exception) { throw new IllegalStateException(exception); }
    }
    private static byte[] randomBytes(int size) { byte[] value = new byte[size]; RANDOM.nextBytes(value); return value; }
    private Usuario user(String email) { return users.findByCorreoIgnoreCase(email)
            .orElseThrow(() -> new IllegalStateException("Cuenta no disponible.")); }
    private static void clearPending(Usuario user) {
        user.setMfaPendingSecretEncrypted(null);
        user.setMfaPendingExpiresAt(null);
    }

    public record Setup(String secret, String otpauthUri) { }
}
