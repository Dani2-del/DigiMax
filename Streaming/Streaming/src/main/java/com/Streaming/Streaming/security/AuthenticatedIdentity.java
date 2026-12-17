package com.Streaming.Streaming.security;

public record AuthenticatedIdentity(String id, String email, String name, String role) {
}
