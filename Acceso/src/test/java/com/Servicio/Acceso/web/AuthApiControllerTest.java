package com.Servicio.Acceso.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;

import com.Servicio.Acceso.model.Usuario;
import com.Servicio.Acceso.repository.UsuarioRepository;
import com.Servicio.Acceso.security.JwtService;
import com.Servicio.Acceso.service.GlobalOperationsService;
import com.Servicio.Acceso.service.UserSessionService;

@ExtendWith(MockitoExtension.class)
class AuthApiControllerTest {

    @Mock
    private UsuarioRepository usuarios;

    @Mock
    private UserDetailsService userDetailsService;

    @Mock
    private JwtService jwtService;

    @Mock
    private UserSessionService userSessions;

    @Mock
    private GlobalOperationsService globalOperations;

    private AuthApiController controller;

    @BeforeEach
    void setUp() {
        controller = new AuthApiController(
                usuarios, userDetailsService, jwtService, userSessions, globalOperations);
        lenient().when(userSessions.isActive(null)).thenReturn(true);
    }

    @Test
    void rejectsWebSessionWithoutBearerToken() {
        assertThat(controller.me(null).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        verify(userDetailsService, never()).loadUserByUsername("persona@example.com");
        verify(usuarios, never()).findByCorreoIgnoreCase("persona@example.com");
    }

    @Test
    void returnsIdentityForValidBearerToken() {
        UserDetails principal = User.withUsername("persona@example.com")
                .password("")
                .authorities(Usuario.ROLE_USER)
                .build();
        Usuario usuario = new Usuario("persona@example.com", "", "Persona");
        usuario.setId("123");
        when(jwtService.extractUsername("token-valido")).thenReturn("persona@example.com");
        when(userDetailsService.loadUserByUsername("persona@example.com")).thenReturn(principal);
        when(jwtService.isTokenValid("token-valido", principal)).thenReturn(true);
        when(usuarios.findByCorreoIgnoreCase("persona@example.com")).thenReturn(Optional.of(usuario));

        var response = controller.me("Bearer token-valido");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isEqualTo(new AuthApiController.CurrentUserResponse(
                "123", "persona@example.com", "Persona", Usuario.ROLE_USER,
                true, false, usuario.getFechaRegistro(), null, null, false));
    }

    @Test
    void returnsOnlyOperationalIdentitiesForAuthorizedTransportRoles() {
        UserDetails conductor = User.withUsername("conductor@example.com")
                .password("")
                .authorities(Usuario.ROLE_CONDUCTOR)
                .build();
        Usuario conductorAccount = new Usuario("conductor@example.com", "", "Conductor");
        conductorAccount.setId("conductor-1");
        conductorAccount.setRole(Usuario.ROLE_CONDUCTOR);
        Usuario target = new Usuario("pasajero@example.com", "", "Pasajero");
        target.setId("user-2");
        when(jwtService.extractUsername("token-valido")).thenReturn("conductor@example.com");
        when(userDetailsService.loadUserByUsername("conductor@example.com")).thenReturn(conductor);
        when(jwtService.isTokenValid("token-valido", conductor)).thenReturn(true);
        when(usuarios.findByCorreoIgnoreCase("conductor@example.com"))
                .thenReturn(Optional.of(conductorAccount));
        when(globalOperations.transportServiceForUser("conductor-1")).thenReturn("TRANSCARIBE");
        when(globalOperations.userIdsForService("TRANSCARIBE")).thenReturn(List.of("user-2"));
        when(usuarios.findAllById(List.of("user-2"))).thenReturn(List.of(target));

        var response = controller.transportIdentities("Bearer token-valido", List.of("user-2"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).containsExactly(new AuthApiController.AuthenticatedUserResponse(
                "user-2", "pasajero@example.com", "Pasajero", Usuario.ROLE_USER,
                true, false, target.getFechaRegistro(), null, null));
    }

    @Test
    void rejectsOperationalIdentityLookupForRegularUsers() {
        UserDetails user = User.withUsername("persona@example.com")
                .password("")
                .authorities(Usuario.ROLE_USER)
                .build();
        when(jwtService.extractUsername("token-valido")).thenReturn("persona@example.com");
        when(userDetailsService.loadUserByUsername("persona@example.com")).thenReturn(user);
        when(jwtService.isTokenValid("token-valido", user)).thenReturn(true);

        var response = controller.transportIdentities("Bearer token-valido", List.of("user-2"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        verify(usuarios, never()).findAllById(List.of("user-2"));
    }

    @Test
    void returnsOnlyMinimalTransportDirectoryFieldsForAuthorizedRoles() {
        UserDetails administrator = User.withUsername("admin@example.com")
                .password("")
                .authorities(Usuario.ROLE_ADMIN)
                .build();
        Usuario target = new Usuario("persona@example.com", "", "Persona");
        target.setId("user-1");
        target.setRole(Usuario.ROLE_USER);
        when(jwtService.extractUsername("token-valido")).thenReturn("admin@example.com");
        when(userDetailsService.loadUserByUsername("admin@example.com")).thenReturn(administrator);
        when(jwtService.isTokenValid("token-valido", administrator)).thenReturn(true);
        when(usuarios.findTransportIdentities(List.of(
                Usuario.ROLE_USER, Usuario.ROLE_MODERATOR, Usuario.ROLE_CONDUCTOR,
                "USER", "MODERATOR", "CONDUCTOR"), PageRequest.of(0, 100))).thenReturn(List.of(target));

        var response = controller.transportDirectory("Bearer token-valido");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).containsExactly(new AuthApiController.TransportIdentity(
                "user-1", "persona@example.com", "Persona", Usuario.ROLE_USER,
                null, true, false, target.getFechaRegistro(), null));
        verify(usuarios, never()).findAll();
    }

    @Test
    void rejectsInvalidTransportDirectoryPage() {
        var response = controller.transportDirectory("invalid", null, -1, 100);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        verify(usuarios, never()).findTransportIdentities(
                org.mockito.ArgumentMatchers.anyList(),
                org.mockito.ArgumentMatchers.any());
    }

    @Test
    void allowsLargeTransportDirectoryPagesForEfficientBulkReads() {
        UserDetails administrator = User.withUsername("admin@example.com")
                .password("")
                .authorities(Usuario.ROLE_ADMIN)
                .build();
        when(jwtService.extractUsername("token-valido")).thenReturn("admin@example.com");
        when(userDetailsService.loadUserByUsername("admin@example.com")).thenReturn(administrator);
        when(jwtService.isTokenValid("token-valido", administrator)).thenReturn(true);
        when(usuarios.findTransportIdentities(
                org.mockito.ArgumentMatchers.anyList(), org.mockito.ArgumentMatchers.eq(PageRequest.of(0, 10000))))
                .thenReturn(List.of());

        var response = controller.transportDirectory("Bearer token-valido", null, 0, 10000);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        var invalidResponse = controller.transportDirectory("invalid", null, 0, 10001);
        assertThat(invalidResponse.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        verify(usuarios).findTransportIdentities(
                org.mockito.ArgumentMatchers.anyList(), org.mockito.ArgumentMatchers.eq(PageRequest.of(0, 10000)));
        verify(usuarios, never()).findTransportIdentities(
                org.mockito.ArgumentMatchers.anyList(), org.mockito.ArgumentMatchers.eq(PageRequest.of(0, 10001)));
    }
}
