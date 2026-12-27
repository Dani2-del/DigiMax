package com.Servicio.Acceso.service;

import java.time.Instant;
import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.Servicio.Acceso.model.SecurityActivityEvent;
import com.Servicio.Acceso.model.Usuario;
import com.Servicio.Acceso.repository.SecurityActivityEventRepository;
import com.Servicio.Acceso.repository.UsuarioRepository;

@Service
public class SecurityActivityService {

    private static final Logger LOGGER = LoggerFactory.getLogger(SecurityActivityService.class);
    private final SecurityActivityEventRepository events;
    private final UsuarioRepository users;

    public SecurityActivityService(SecurityActivityEventRepository events, UsuarioRepository users) {
        this.events = events;
        this.users = users;
    }

    public void record(String email, String type, String description) {
        try {
            users.findByCorreoIgnoreCase(email).ifPresent(user -> {
                SecurityActivityEvent event = new SecurityActivityEvent();
                event.setUsuarioId(user.getId());
                event.setTipo(type);
                event.setDescripcion(description);
                event.setOcurrioEn(Instant.now());
                events.insert(event);
            });
        } catch (RuntimeException exception) {
            LOGGER.warn("No se pudo guardar un evento del centro de seguridad.", exception);
        }
    }

    /** Stores a successful login and its durable email notice in the same Mongo document. */
    public void recordLogin(Usuario user, String type, String description) {
        recordLoginForUserId(user == null ? null : user.getId(), type, description);
    }

    /** Stores the event using the authenticated account id without another user lookup. */
    public void recordLoginForUserId(String userId, String type, String description) {
        if (userId == null || userId.isBlank()) {
            return;
        }
        try {
            Instant now = Instant.now();
            SecurityActivityEvent event = new SecurityActivityEvent();
            event.setUsuarioId(userId);
            event.setTipo(type);
            event.setDescripcion(description);
            event.setOcurrioEn(now);
            event.setEmailNotificationStatus("PENDING");
            event.setEmailNotificationAttempts(0);
            event.setEmailNotificationNextAttemptAt(now);
            events.insert(event);
        } catch (RuntimeException exception) {
            LOGGER.warn("No se pudo guardar el evento de inicio de sesión ni su aviso pendiente.", exception);
        }
    }

    public void recordLogin(String email, String type, String description) {
        try {
            users.findByCorreoIgnoreCase(email).ifPresent(user -> recordLogin(user, type, description));
        } catch (RuntimeException exception) {
            LOGGER.warn("No se pudo registrar el inicio de sesión ni programar su aviso.", exception);
        }
    }

    public List<SecurityActivityEvent> recent(String userId) {
        return events.findTop30ByUsuarioIdOrderByOcurrioEnDesc(userId);
    }

    public Page<SecurityActivityEvent> page(String userId, int page, int size) {
        return events.findByUsuarioIdOrderByOcurrioEnDesc(userId,
                PageRequest.of(Math.max(0, page), Math.max(1, Math.min(size, 20))));
    }
}
