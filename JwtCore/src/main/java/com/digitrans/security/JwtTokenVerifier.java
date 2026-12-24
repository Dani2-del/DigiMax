package com.digitrans.security;

import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;

/** Verifies user JWTs locally using Acceso's RSA public key. */
public final class JwtTokenVerifier {

    private final PublicKey publicKey;

    public JwtTokenVerifier(String pem) {
        try {
            String encoded = pem == null ? "" : pem.replace("\\n", "\n")
                    .replaceAll("-----BEGIN PUBLIC KEY-----|-----END PUBLIC KEY-----|\\s", "");
            if (encoded.isBlank()) throw new IllegalArgumentException("JWT public key is empty");
            this.publicKey = KeyFactory.getInstance("RSA")
                    .generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(encoded)));
        } catch (Exception exception) {
            throw new IllegalArgumentException("APP_JWT_PUBLIC_KEY must contain a valid RSA public key PEM", exception);
        }
    }

    public JwtIdentity verifyUserSession(String token) {
        Claims claims = Jwts.parser().verifyWith(publicKey).build()
                .parseSignedClaims(token).getPayload();
        String sessionId = claims.getId();
        if (sessionId == null || sessionId.isBlank() || claims.get("tokenUse") != null) {
            throw new IllegalArgumentException("JWT is not a revocable user session");
        }
        Date expiration = claims.getExpiration();
        if (expiration == null || !expiration.after(new Date())) {
            throw new IllegalArgumentException("JWT has expired");
        }
        String id = string(claims, "uid");
        String email = claims.getSubject();
        String role = string(claims, "role");
        if (id == null || email == null || role == null || !Boolean.TRUE.equals(claims.get("active", Boolean.class))) {
            throw new IllegalArgumentException("JWT user claims are incomplete or inactive");
        }
        List<String> roles = claims.get("roles", List.class);
        return new JwtIdentity(id, email, string(claims, "name"), role, true,
                Boolean.TRUE.equals(claims.get("verified", Boolean.class)),
                string(claims, "serviceAssignment"), localDate(claims.get("registeredAt")),
                string(claims, "phone"), Boolean.TRUE.equals(claims.get("hasPassword", Boolean.class)),
                Boolean.TRUE.equals(claims.get("googleLinked", Boolean.class)), sessionId,
                expiration.toInstant().getEpochSecond(), roles == null ? List.of(role) : roles);
    }

    private static String string(Map<String, Object> claims, String name) {
        Object value = claims.get(name);
        return value instanceof String text ? text : null;
    }

    private static LocalDateTime localDate(Object value) {
        if (value instanceof Date date) return LocalDateTime.ofInstant(date.toInstant(), ZoneOffset.UTC);
        if (value instanceof String text) {
            try { return LocalDateTime.parse(text); } catch (RuntimeException ignored) { return null; }
        }
        if (value instanceof Number number) return LocalDateTime.ofInstant(Instant.ofEpochMilli(number.longValue()), ZoneOffset.UTC);
        return null;
    }
}
