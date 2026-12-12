package com.Servicio.Acceso.web;

import java.util.List;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.Servicio.Acceso.repository.UsuarioRepository;
import com.Servicio.Acceso.security.JwtAuthenticationFilter;
import com.Servicio.Acceso.service.UserSessionService;
import com.Servicio.Acceso.service.SecurityActivityService;
import com.Servicio.Acceso.service.SecurityAlertService;

@RestController
@RequestMapping("/api/account/sessions")
public class UserSessionController {

    private final UsuarioRepository users;
    private final UserSessionService sessions;
    private final SecurityActivityService activity;
    private final SecurityAlertService alerts;

    public UserSessionController(UsuarioRepository users, UserSessionService sessions,
            SecurityActivityService activity, SecurityAlertService alerts) {
        this.users = users;
        this.sessions = sessions;
        this.activity = activity;
        this.alerts = alerts;
    }

    @GetMapping
    public ResponseEntity<List<UserSessionService.SessionView>> list(
            @AuthenticationPrincipal UserDetails principal,
            @RequestAttribute(name = JwtAuthenticationFilter.SESSION_ID_ATTRIBUTE, required = false)
                    String currentSessionId) {
        if (currentSessionId == null || currentSessionId.isBlank()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).cacheControl(CacheControl.noStore()).build();
        }
        String userId = users.findByCorreoIgnoreCase(principal.getUsername())
                .orElseThrow(() -> new org.springframework.web.server.ResponseStatusException(
                        HttpStatus.UNAUTHORIZED))
                .getId();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(sessions.activeSessions(userId, currentSessionId));
    }

    @DeleteMapping("/{sessionId}")
    public ResponseEntity<RevokeResult> closeOne(
            @AuthenticationPrincipal UserDetails principal,
            @PathVariable String sessionId,
            @RequestAttribute(name = JwtAuthenticationFilter.SESSION_ID_ATTRIBUTE, required = false)
                    String currentSessionId) {
        if (currentSessionId == null || currentSessionId.isBlank()) {
            return ResponseEntity.<RevokeResult>status(HttpStatus.UNAUTHORIZED)
                    .cacheControl(CacheControl.noStore()).build();
        }
        String userId = userId(principal);
        boolean revoked = sessions.revoke(userId, sessionId);
        if (revoked) {
            activity.record(principal.getUsername(), "SESSION_REVOKED", "Se cerró una sesión desde el centro de seguridad.");
            alerts.notify(principal.getUsername(), "Se cerró una sesión desde el centro de seguridad.");
        }
        return revoked
                ? ResponseEntity.ok().cacheControl(CacheControl.noStore())
                        .body(new RevokeResult(1, sessionId.equals(currentSessionId)))
                : ResponseEntity.<RevokeResult>notFound().cacheControl(CacheControl.noStore()).build();
    }

    @PostMapping("/close-others")
    public ResponseEntity<RevokeResult> closeOthers(
            @AuthenticationPrincipal UserDetails principal,
            @RequestAttribute(name = JwtAuthenticationFilter.SESSION_ID_ATTRIBUTE, required = false)
                    String currentSessionId) {
        if (currentSessionId == null || currentSessionId.isBlank()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).cacheControl(CacheControl.noStore()).build();
        }
        int count = sessions.revokeAll(userId(principal), currentSessionId);
        activity.record(principal.getUsername(), "SESSIONS_REVOKED", "Se cerraron las sesiones de otros dispositivos.");
        if (count > 0) alerts.notify(principal.getUsername(), "Se cerraron las sesiones de otros dispositivos.");
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new RevokeResult(count, false));
    }

    @DeleteMapping("/current")
    public ResponseEntity<Void> closeCurrent(
            @AuthenticationPrincipal UserDetails principal,
            @RequestAttribute(name = JwtAuthenticationFilter.SESSION_ID_ATTRIBUTE, required = false)
                    String currentSessionId) {
        if (currentSessionId == null || currentSessionId.isBlank()
                || !sessions.revoke(userId(principal), currentSessionId)) {
            return ResponseEntity.<Void>status(HttpStatus.UNAUTHORIZED)
                    .cacheControl(CacheControl.noStore()).build();
        }
        activity.record(principal.getUsername(), "SESSION_REVOKED", "Se cerró la sesión actual.");
        alerts.notify(principal.getUsername(), "Se cerró una sesión.");
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    @DeleteMapping
    public ResponseEntity<RevokeResult> closeAll(
            @AuthenticationPrincipal UserDetails principal,
            @RequestAttribute(name = JwtAuthenticationFilter.SESSION_ID_ATTRIBUTE, required = false)
                    String currentSessionId) {
        if (currentSessionId == null || currentSessionId.isBlank()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).cacheControl(CacheControl.noStore()).build();
        }
        int count = sessions.revokeAll(userId(principal), null);
        activity.record(principal.getUsername(), "SESSIONS_REVOKED", "Se cerraron todas las sesiones.");
        alerts.notify(principal.getUsername(), "Se cerraron todas las sesiones.");
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new RevokeResult(count, true));
    }

    private String userId(UserDetails principal) {
        return users.findByCorreoIgnoreCase(principal.getUsername())
                .orElseThrow(() -> new org.springframework.web.server.ResponseStatusException(
                        HttpStatus.UNAUTHORIZED))
                .getId();
    }

    public record RevokeResult(int closedSessions, boolean currentSessionClosed) { }
}
