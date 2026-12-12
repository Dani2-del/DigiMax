package com.Servicio.Comunicaciones.security;

public record AuthenticatedIdentity(String id, String email, String name, String role) {
}
