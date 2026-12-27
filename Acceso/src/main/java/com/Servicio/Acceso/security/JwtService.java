package com.Servicio.Acceso.security;

import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Base64;
import java.util.Date;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Service;

import com.Servicio.Acceso.model.Usuario;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;

@Service
public class JwtService {

    private final PrivateKey privateKey;
    private final PublicKey publicKey;
    private final long expirationMillis;

    public JwtService(@Value("${app.jwt.private-key:${APP_JWT_PRIVATE_KEY:}}") String pem,
            @Value("${app.jwt.public-key:${APP_JWT_PUBLIC_KEY:}}") String publicPem,
            @Value("${app.jwt.expiration-ms}") long expirationMillis) {
        this.privateKey = parsePrivateKey(pem);
        this.publicKey = parsePublicKey(publicPem);
        this.expirationMillis = expirationMillis;
    }

    public String generateToken(UserDetails userDetails) {
        Date issuedAt = new Date();
        return Jwts.builder().subject(userDetails.getUsername())
                .claim("roles", roles(userDetails)).claim("tokenUse", "SERVICE")
                .issuedAt(issuedAt).expiration(new Date(issuedAt.getTime() + expirationMillis))
                .signWith(privateKey, Jwts.SIG.RS256).compact();
    }

    public String generateSessionToken(UserDetails userDetails, String sessionId, Usuario account) {
        if (sessionId == null || sessionId.isBlank()) throw new IllegalArgumentException("Se requiere un identificador de sesiÃ³n.");
        Date issuedAt = new Date();
        return Jwts.builder().subject(userDetails.getUsername()).id(sessionId)
                .claim("roles", roles(userDetails))
                .claim("uid", account.getId()).claim("name", account.getNombre())
                .claim("role", account.getRole()).claim("active", account.isActivo())
                .claim("verified", account.isVerificado()).claim("serviceAssignment", account.getServicioAsignado())
                .claim("registeredAt", account.getFechaRegistro() == null ? null : account.getFechaRegistro().toString())
                .claim("phone", account.getTelefono()).claim("hasPassword", account.getPasswordHash() != null && !account.getPasswordHash().isBlank())
                .claim("googleLinked", account.isGoogleLinked())
                .issuedAt(issuedAt).expiration(new Date(issuedAt.getTime() + expirationMillis))
                .signWith(privateKey, Jwts.SIG.RS256).compact();
    }

    public String generateSessionToken(AuthenticatedUserPrincipal principal, String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            throw new IllegalArgumentException("Se requiere un identificador de sesion.");
        }
        Date issuedAt = new Date();
        return Jwts.builder().subject(principal.getUsername()).id(sessionId)
                .claim("roles", roles(principal))
                .claim("uid", principal.id()).claim("name", principal.name())
                .claim("role", principal.role()).claim("active", principal.active())
                .claim("verified", principal.verified()).claim("serviceAssignment", principal.serviceAssignment())
                .claim("registeredAt", principal.registeredAt() == null ? null : principal.registeredAt().toString())
                .claim("phone", principal.phone()).claim("hasPassword", principal.hasPassword())
                .claim("googleLinked", principal.googleLinked())
                .issuedAt(issuedAt).expiration(new Date(issuedAt.getTime() + expirationMillis))
                .signWith(privateKey, Jwts.SIG.RS256).compact();
    }

    public String extractSessionId(String token) { return claims(token).getId(); }
    public Date extractExpiration(String token) { return claims(token).getExpiration(); }

    public String extractUsername(String token) { return claims(token).getSubject(); }

    public boolean isTokenValid(String token, UserDetails userDetails) {
        Claims tokenClaims = claims(token);
        return tokenClaims.getSubject() != null
                && tokenClaims.getSubject().equals(userDetails.getUsername())
                && tokenClaims.getExpiration() != null
                && tokenClaims.getExpiration().after(new Date())
                && userDetails.isEnabled()
                && userDetails.isAccountNonLocked();
    }

    private Claims claims(String token) {
        // Acceso's own filter validates user sessions; this parser is for trusted local issuance metadata.
        return Jwts.parser().verifyWith(publicKey).build()
                .parseSignedClaims(token).getPayload();
    }

    private static List<String> roles(UserDetails userDetails) {
        return userDetails.getAuthorities().stream().map(GrantedAuthority::getAuthority).toList();
    }

    private static PrivateKey parsePrivateKey(String pem) {
        try {
            String encoded = pem == null ? "" : pem.replace("\\n", "\n")
                    .replaceAll("-----BEGIN PRIVATE KEY-----|-----END PRIVATE KEY-----|\\s", "");
            if (encoded.isBlank()) throw new IllegalArgumentException("APP_JWT_PRIVATE_KEY is empty");
            return KeyFactory.getInstance("RSA")
                    .generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(encoded)));
        } catch (Exception exception) {
            throw new IllegalArgumentException("APP_JWT_PRIVATE_KEY must contain a valid PKCS#8 RSA PEM", exception);
        }
    }

    private static PublicKey parsePublicKey(String pem) {
        try {
            String encoded = pem == null ? "" : pem.replace("\\n", "\n")
                    .replaceAll("-----BEGIN PUBLIC KEY-----|-----END PUBLIC KEY-----|\\s", "");
            if (encoded.isBlank()) throw new IllegalArgumentException("APP_JWT_PUBLIC_KEY is empty");
            return KeyFactory.getInstance("RSA")
                    .generatePublic(new java.security.spec.X509EncodedKeySpec(Base64.getDecoder().decode(encoded)));
        } catch (Exception exception) {
            throw new IllegalArgumentException("APP_JWT_PUBLIC_KEY must contain a valid RSA public key PEM", exception);
        }
    }
}
