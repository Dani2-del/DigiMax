package com.Servicio.Acceso.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.Servicio.Acceso.repository.UsuarioRepository;

@Service
public class SecurityAlertService {
    private static final Logger LOGGER = LoggerFactory.getLogger(SecurityAlertService.class);
    private final UsuarioRepository users;
    private final EmailService mail;

    public SecurityAlertService(UsuarioRepository users, EmailService mail) {
        this.users = users;
        this.mail = mail;
    }

    public void notify(String email, String action) {
        users.findByCorreoIgnoreCase(email).ifPresent(user -> {
            try {
                mail.enviarAlertaSeguridad(user.getCorreo(), user.getNombre(), action);
            } catch (RuntimeException exception) {
                LOGGER.warn("No se pudo enviar una alerta de seguridad por correo.", exception);
            }
        });
    }
}
