package com.Servicio.Acceso.security;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

/** Request-safe account fields already loaded while authenticating the token. */
public final class AuthenticatedUserPrincipal implements UserDetails, Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private final String id;
    private final String email;
    private final String name;
    private final String passwordHash;
    private final String role;
    private final String phone;
    private final String serviceAssignment;
    private final LocalDateTime registeredAt;
    private final boolean active;
    private final boolean verified;
    private final boolean googleLinked;
    private final boolean mfaEnabled;
    private final int mfaRecoveryCodesRemaining;

    public AuthenticatedUserPrincipal(String id, String email, String name, String passwordHash,
            String role, String phone, String serviceAssignment, LocalDateTime registeredAt,
            boolean active, boolean verified, boolean googleLinked, boolean mfaEnabled,
            int mfaRecoveryCodesRemaining) {
        this.id = id;
        this.email = email;
        this.name = name;
        this.passwordHash = passwordHash == null ? "" : passwordHash;
        this.role = role;
        this.phone = phone;
        this.serviceAssignment = serviceAssignment;
        this.registeredAt = registeredAt;
        this.active = active;
        this.verified = verified;
        this.googleLinked = googleLinked;
        this.mfaEnabled = mfaEnabled;
        this.mfaRecoveryCodesRemaining = Math.max(0, mfaRecoveryCodesRemaining);
    }

    public String id() { return id; }
    public String email() { return email; }
    public String name() { return name; }
    public String role() { return role; }
    public String phone() { return phone; }
    public String serviceAssignment() { return serviceAssignment; }
    public LocalDateTime registeredAt() { return registeredAt; }
    public boolean active() { return active; }
    public boolean verified() { return verified; }
    public boolean googleLinked() { return googleLinked; }
    public boolean mfaEnabled() { return mfaEnabled; }
    public int mfaRecoveryCodesRemaining() { return mfaRecoveryCodesRemaining; }
    public boolean hasPassword() { return !passwordHash.isBlank(); }

    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return List.of(new SimpleGrantedAuthority(role));
    }

    @Override
    public String getPassword() { return passwordHash; }

    @Override
    public String getUsername() { return email; }

    @Override
    public boolean isAccountNonExpired() { return true; }

    @Override
    public boolean isAccountNonLocked() { return verified; }

    @Override
    public boolean isCredentialsNonExpired() { return true; }

    @Override
    public boolean isEnabled() { return active; }
}
