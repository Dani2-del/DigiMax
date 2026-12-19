package com.Streaming.Streaming.security;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.TestingAuthenticationToken;

class RolesStreamingTest {

    @Test
    void administradorYModeradorPuedenAdministrar() {
        var admin = new TestingAuthenticationToken("a", null, "ROLE_ADMIN");
        var moderador = new TestingAuthenticationToken("m", null, "ROLE_MODERATOR", "MODERATOR_STREAMING");
        assertThat(RolesStreaming.puedeAdministrar(admin)).isTrue();
        assertThat(RolesStreaming.etiqueta(admin)).isEqualTo("Administrador");
        assertThat(RolesStreaming.puedeAdministrar(moderador)).isTrue();
        assertThat(RolesStreaming.etiqueta(moderador)).isEqualTo("Moderador");
    }

    @Test
    void usuarioYModeradorDeOtroServicioNoAdministran() {
        var usuario = new TestingAuthenticationToken("u", null, "ROLE_USER");
        var otroServicio = new TestingAuthenticationToken("m", null, "ROLE_MODERATOR", "MODERATOR_RECARGAS_MOVIL");
        assertThat(RolesStreaming.puedeAdministrar(usuario)).isFalse();
        assertThat(RolesStreaming.etiqueta(usuario)).isEqualTo("Usuario");
        assertThat(RolesStreaming.puedeAdministrar(otroServicio)).isFalse();
        assertThat(RolesStreaming.puedeAdministrar(null)).isFalse();
    }
}
