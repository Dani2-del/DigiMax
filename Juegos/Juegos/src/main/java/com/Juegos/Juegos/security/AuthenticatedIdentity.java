package com.Juegos.Juegos.security;

public record AuthenticatedIdentity(String id, String email, String name, String role) { }
