package com.Servicio.Comunicaciones.security;

public record AuthenticatedIdentity(String id, String email, String name, String role, String serviceAssignment) {
    public AuthenticatedIdentity(String id, String email, String name, String role) {
        this(id, email, name, role, null);
    }
}
