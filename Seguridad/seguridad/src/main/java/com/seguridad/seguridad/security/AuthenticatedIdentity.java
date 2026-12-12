package com.seguridad.seguridad.security;

public record AuthenticatedIdentity(String id, String email, String name, String role,
        boolean hasPassword, boolean googleLinked, boolean verified) { }
