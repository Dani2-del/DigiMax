package com.digitrans.security;

import java.time.LocalDateTime;
import java.util.List;

/** Claims carried by a signed, revocable DigiTrans user session. */
public record JwtIdentity(
        String id,
        String email,
        String name,
        String role,
        boolean active,
        boolean verified,
        String serviceAssignment,
        LocalDateTime registeredAt,
        String phone,
        boolean hasPassword,
        boolean googleLinked,
        String sessionId,
        long expiresAtEpochSeconds,
        List<String> roles) {
}
