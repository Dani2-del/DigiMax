package com.Streaming.Streaming.security;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;

/**
 * Roles del módulo. Un administrador global o el moderador asignado al servicio
 * {@code STREAMING} en Acceso pueden usar el panel {@code /admin}; todos los usuarios con sesión
 * (incluidos ellos) pueden usar la vista de usuario para comprar y activar.
 */
public final class RolesStreaming {

    public static final String SERVICIO = "STREAMING";
    public static final String AUTORIDAD_ADMIN = "ROLE_ADMIN";
    public static final String AUTORIDAD_MODERADOR = "MODERATOR_STREAMING";

    private RolesStreaming() {
    }

    public static boolean esAdministrador(Authentication authentication) {
        return tiene(authentication, AUTORIDAD_ADMIN);
    }

    public static boolean esModerador(Authentication authentication) {
        return tiene(authentication, AUTORIDAD_MODERADOR);
    }

    public static boolean puedeAdministrar(Authentication authentication) {
        return esAdministrador(authentication) || esModerador(authentication);
    }

    /** Nombre del rol para mostrarlo en pantalla. */
    public static String etiqueta(Authentication authentication) {
        if (esAdministrador(authentication)) {
            return "Administrador";
        }
        return esModerador(authentication) ? "Moderador" : "Usuario";
    }

    private static boolean tiene(Authentication authentication, String autoridad) {
        if (authentication == null) {
            return false;
        }
        for (GrantedAuthority granted : authentication.getAuthorities()) {
            if (autoridad.equals(granted.getAuthority())) {
                return true;
            }
        }
        return false;
    }
}
