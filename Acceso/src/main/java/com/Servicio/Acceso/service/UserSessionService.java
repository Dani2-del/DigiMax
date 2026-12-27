package com.Servicio.Acceso.service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.time.Duration;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import com.Servicio.Acceso.model.UserSession;
import com.Servicio.Acceso.repository.UserSessionRepository;
import com.Servicio.Acceso.repository.UsuarioRepository;
import com.Servicio.Acceso.security.AuthenticatedUserPrincipal;
import com.Servicio.Acceso.security.JwtService;

import jakarta.servlet.http.HttpServletRequest;

@Service
public class UserSessionService {

    private final UserSessionRepository sessions;
    private final UsuarioRepository users;
    private final JwtService jwtService;
    private final StringRedisTemplate redis;

    public UserSessionService(UserSessionRepository sessions, UsuarioRepository users, JwtService jwtService,
            StringRedisTemplate redis) {
        this.sessions = sessions;
        this.users = users;
        this.jwtService = jwtService;
        this.redis = redis;
    }

    public String createSessionToken(UserDetails user, HttpServletRequest request) {
        var account = users.findByCorreoIgnoreCase(user.getUsername())
                .orElseThrow(() -> new IllegalStateException("No se encontró la cuenta autenticada."));
        String sessionId = UUID.randomUUID().toString();
        String token = jwtService.generateSessionToken(user, sessionId, account);
        Instant now = Instant.now();

        UserSession session = new UserSession();
        session.setId(sessionId);
        session.setUsuarioId(account.getId());
        session.setUserAgent(limit(request.getHeader("User-Agent"), 512));
        session.setCreadaEn(now);
        session.setUltimaActividadEn(now);
        session.setExpiraEn(jwtService.extractExpiration(token).toInstant());
        sessions.insert(session);
        return token;
    }

    /** Creates a session from the account data already loaded by authentication. */
    public String createSessionToken(AuthenticatedUserPrincipal principal, HttpServletRequest request) {
        String sessionId = UUID.randomUUID().toString();
        String token = jwtService.generateSessionToken(principal, sessionId);
        Instant now = Instant.now();
        UserSession session = new UserSession();
        session.setId(sessionId);
        session.setUsuarioId(principal.id());
        session.setUserAgent(limit(request.getHeader("User-Agent"), 512));
        session.setCreadaEn(now);
        session.setUltimaActividadEn(now);
        session.setExpiraEn(jwtService.extractExpiration(token).toInstant());
        sessions.insert(session);
        return token;
    }

    public String rotateSessionToken(UserDetails user, HttpServletRequest request) {
        String token = createSessionToken(user, request);
        var account = users.findByCorreoIgnoreCase(user.getUsername())
                .orElseThrow(() -> new IllegalStateException("No se encontró la cuenta autenticada."));
        revokeAll(account.getId(), jwtService.extractSessionId(token));
        return token;
    }

    public boolean isActive(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            return true; // Los tokens internos no representan sesiones web revocables.
        }
        if (Boolean.TRUE.equals(redis.hasKey(revocationKey(sessionId)))) return false;
        Instant now = Instant.now();
        Optional<UserSession> match = sessions.findById(sessionId);
        if (match.isEmpty()) {
            return false;
        }
        UserSession session = match.get();
        if (session.getRevocadaEn() != null || session.getExpiraEn() == null
                || !session.getExpiraEn().isAfter(now)) {
            return false;
        }
        if (session.getUltimaActividadEn() == null
                || session.getUltimaActividadEn().isBefore(now.minusSeconds(300))) {
            session.setUltimaActividadEn(now);
            sessions.save(session);
        }
        return true;
    }

    public void revokeToken(String token) {
        if (token == null || token.isBlank()) {
            return;
        }
        String sessionId = jwtService.extractSessionId(token);
        if (sessionId == null) {
            return;
        }
        sessions.findById(sessionId).ifPresent(session -> {
            if (session.getRevocadaEn() == null) {
                markRevoked(session.getId(), session.getExpiraEn());
                session.setRevocadaEn(Instant.now());
                sessions.save(session);
            }
        });
    }

    public int revokeAllExceptEmail(String email, String exceptSessionId) {
        return users.findByCorreoIgnoreCase(email)
                .map(user -> revokeAll(user.getId(), exceptSessionId))
                .orElse(0);
    }

    public List<SessionView> activeSessions(String userId, String currentSessionId) {
        Instant now = Instant.now();
        return sessions.findByUsuarioIdAndRevocadaEnIsNullAndExpiraEnAfter(userId, now,
                        PageRequest.of(0, 100, Sort.by(Sort.Direction.DESC, "creadaEn")))
                .stream()
                .map(session -> new SessionView(session.getId(), session.getUserAgent(),
                        session.getCreadaEn(), session.getUltimaActividadEn(), session.getExpiraEn(),
                        session.getId().equals(currentSessionId)))
                .toList();
    }

    public boolean revoke(String userId, String sessionId) {
        Optional<UserSession> match = sessions.findByIdAndUsuarioIdAndRevocadaEnIsNullAndExpiraEnAfter(
                sessionId, userId, Instant.now());
        if (match.isEmpty()) {
            return false;
        }
        UserSession session = match.get();
        markRevoked(session.getId(), session.getExpiraEn());
        session.setRevocadaEn(Instant.now());
        sessions.save(session);
        return true;
    }

    public int revokeAll(String userId, String exceptSessionId) {
        Instant now = Instant.now();
        List<UserSession> active = sessions
                .findByUsuarioIdAndRevocadaEnIsNullAndExpiraEnAfterOrderByCreadaEnDesc(userId, now);
        List<UserSession> toRevoke = new ArrayList<>();
        for (UserSession session : active) {
            if (exceptSessionId == null || !exceptSessionId.equals(session.getId())) {
                markRevoked(session.getId(), session.getExpiraEn());
                session.setRevocadaEn(now);
                toRevoke.add(session);
            }
        }
        sessions.saveAll(toRevoke);
        return toRevoke.size();
    }

    public record SessionView(String id, String userAgent, Instant createdAt,
            Instant lastActivityAt, Instant expiresAt, boolean current) { }

    private static String limit(String value, int maxLength) {
        if (value == null) {
            return "";
        }
        return value.length() <= maxLength ? value : value.substring(0, maxLength);
    }

    private static String revocationKey(String sessionId) { return "auth:revoked:" + sessionId; }

    private void markRevoked(String sessionId, Instant expiresAt) {
        if (sessionId == null || expiresAt == null) return;
        Duration ttl = Duration.between(Instant.now(), expiresAt);
        if (ttl.isNegative() || ttl.isZero()) return;
        redis.opsForValue().set(revocationKey(sessionId), "1", ttl);
    }
}
