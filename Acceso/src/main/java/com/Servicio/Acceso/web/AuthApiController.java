package com.Servicio.Acceso.web;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import java.util.HashMap;
import java.util.Map;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import com.Servicio.Acceso.model.Usuario;
import com.Servicio.Acceso.repository.UsuarioRepository;
import com.Servicio.Acceso.security.JwtService;
import com.Servicio.Acceso.security.AuthenticatedUserPrincipal;
import com.Servicio.Acceso.service.GlobalOperationsService;
import com.Servicio.Acceso.service.UserSessionService;

import io.jsonwebtoken.JwtException;

@RestController
@RequestMapping("/api/auth")
public class AuthApiController {

    private static final Set<String> TRANSPORT_SERVICES = Set.of(
            "TRANSCARIBE", "TRANSMILENIO", "TRANSMETRO");

    private final UsuarioRepository usuarios;
    private final UserDetailsService userDetailsService;
    private final JwtService jwtService;
    private final UserSessionService userSessions;
    private final GlobalOperationsService globalOperations;

    public AuthApiController(UsuarioRepository usuarios, UserDetailsService userDetailsService,
            JwtService jwtService, UserSessionService userSessions,
            GlobalOperationsService globalOperations) {
        this.usuarios = usuarios;
        this.userDetailsService = userDetailsService;
        this.jwtService = jwtService;
        this.userSessions = userSessions;
        this.globalOperations = globalOperations;
    }

    @GetMapping("/me")
    public ResponseEntity<CurrentUserResponse> me(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.isAuthenticated()
                && authentication.getPrincipal() instanceof UserDetails authenticatedPrincipal) {
            if (authenticatedPrincipal instanceof AuthenticatedUserPrincipal principal) {
                return ResponseEntity.ok()
                        .cacheControl(CacheControl.noStore())
                        .body(new CurrentUserResponse(
                                principal.id(), principal.email(), principal.name(), normalizeRole(principal.role()),
                                principal.active(), principal.verified(), principal.registeredAt(), principal.phone(),
                                principal.serviceAssignment(), principal.hasPassword(), principal.googleLinked()));
            }
            Usuario usuario = usuarios.findByCorreoIgnoreCase(authenticatedPrincipal.getUsername()).orElse(null);
            return usuario == null ? unauthorized() : authenticatedUser(usuario);
        }

        // Keep the explicit validation for direct callers outside the normal security filter chain.
        if (authorization == null || !authorization.startsWith("Bearer ")) {
            return unauthorized();
        }

        try {
            String token = authorization.substring(7);
            UserDetails principal = userDetailsService.loadUserByUsername(jwtService.extractUsername(token));
            if (!principal.isEnabled() || !principal.isAccountNonLocked()
                    || !jwtService.isTokenValid(token, principal)
                    || !userSessions.isActive(jwtService.extractSessionId(token))) {
                return unauthorized();
            }
            Usuario usuario = usuarios.findByCorreoIgnoreCase(principal.getUsername()).orElse(null);
            if (usuario == null) {
                return unauthorized();
            }
            return authenticatedUser(usuario);
        } catch (JwtException | IllegalArgumentException | UsernameNotFoundException exception) {
            return unauthorized();
        }
    }

    @GetMapping("/transfer-recipient/{id}")
    public ResponseEntity<?> transferRecipient(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @PathVariable String id) {
        UserDetails principal = validPrincipal(authorization);
        if (principal == null) {
            return unauthorized();
        }
        Usuario requester = usuarios.findByCorreoIgnoreCase(principal.getUsername()).orElse(null);
        if (requester == null || !requester.isActivo() || !requester.isVerificado()) {
            return ResponseEntity.status(403).cacheControl(CacheControl.noStore())
                    .body(new TransferRecipientError(
                            "La cuenta que inició la búsqueda no está activa y verificada."));
        }
        Usuario recipient = usuarios.findById(id).orElse(null);
        if (recipient == null || !recipient.isActivo() || !recipient.isVerificado()) {
            return ResponseEntity.status(404).cacheControl(CacheControl.noStore())
                    .body(new TransferRecipientError(
                            "La cuenta asociada a esa llave no está activa y verificada para recibir transferencias."));
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new TransferRecipientResponse(recipient.getId(), recipient.getNombre()));
    }

    @GetMapping("/administrative-contacts")
    public ResponseEntity<List<AdministrativeContact>> administrativeContacts(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        UserDetails principal = validPrincipal(authorization);
        if (principal == null || !mayReadOperationalContacts(principal)) {
            return ResponseEntity.status(401).cacheControl(CacheControl.noStore()).build();
        }
        List<AdministrativeContact> contacts = usuarios.findAll().stream()
                .filter(usuario -> usuario.isActivo()
                        && (Usuario.ROLE_ADMIN.equals(normalizeRole(usuario.getRole()))
                                || (Usuario.ROLE_MODERATOR.equals(normalizeRole(usuario.getRole()))
                                        && isTransportService(usuario.getServicioAsignado()))))
                .filter(usuario -> StringUtils.hasText(usuario.getCorreo()))
                .map(usuario -> new AdministrativeContact(
                        usuario.getId(), usuario.getCorreo(), normalizeRole(usuario.getRole())))
                .toList();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(contacts);
    }

    @GetMapping("/transport-directory")
    public ResponseEntity<List<TransportIdentity>> transportDirectory(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(required = false) String role,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "100") int size) {
        if (page < 0 || size < 1 || size > 10000) {
            return ResponseEntity.badRequest().cacheControl(CacheControl.noStore()).build();
        }
        UserDetails principal = validPrincipal(authorization);
        if (principal == null || !mayReadTransportDirectory(principal)) {
            return ResponseEntity.status(401).cacheControl(CacheControl.noStore()).build();
        }
        List<String> roles;
        if (!StringUtils.hasText(role)) {
            roles = List.of(Usuario.ROLE_USER, Usuario.ROLE_MODERATOR, Usuario.ROLE_CONDUCTOR,
                    "USER", "MODERATOR", "CONDUCTOR");
        } else {
            String normalizedRole = normalizeRole(role);
            if (!List.of(Usuario.ROLE_USER, Usuario.ROLE_MODERATOR, Usuario.ROLE_CONDUCTOR)
                    .contains(normalizedRole)) {
                return ResponseEntity.badRequest().cacheControl(CacheControl.noStore()).build();
            }
            roles = List.of(normalizedRole, normalizedRole.substring("ROLE_".length()));
        }
        String serviceScope = transportServiceScope(principal);
        List<Usuario> identityPage = serviceScope == null
                ? usuarios.findTransportIdentities(roles, PageRequest.of(page, size))
                : usuarios.findTransportIdentitiesByIds(
                        globalOperations.userIdsForService(serviceScope), roles, PageRequest.of(page, size));
        List<TransportIdentity> identities = identityPage.stream()
                .filter(usuario -> StringUtils.hasText(usuario.getId()))
                .map(usuario -> new TransportIdentity(
                        usuario.getId(), usuario.getCorreo(), usuario.getNombre(),
                        normalizeRole(usuario.getRole()), usuario.getServicioAsignado(),
                        usuario.isActivo(), usuario.isVerificado(), usuario.getFechaRegistro(),
                        usuario.getTelefono()))
                .toList();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(identities);
    }

    public ResponseEntity<List<TransportIdentity>> transportDirectory(String authorization) {
        return transportDirectory(authorization, null, 0, 100);
    }

    @PostMapping("/transport-identities")
    public ResponseEntity<List<AuthenticatedUserResponse>> transportIdentities(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody List<String> ids) {
        UserDetails principal = validPrincipal(authorization);
        if (principal == null || !mayReadTransportDirectory(principal)) {
            return ResponseEntity.status(401).cacheControl(CacheControl.noStore()).build();
        }
        if (ids == null || ids.isEmpty() || ids.size() > 1000
                || ids.stream().anyMatch(id -> !StringUtils.hasText(id))) {
            return ResponseEntity.badRequest().cacheControl(CacheControl.noStore()).build();
        }
        List<String> distinctIds = ids.stream().distinct().toList();
        String serviceScope = transportServiceScope(principal);
        if (serviceScope != null) {
            Set<String> permittedIds = Set.copyOf(globalOperations.userIdsForService(serviceScope));
            distinctIds = distinctIds.stream().filter(permittedIds::contains).toList();
            if (distinctIds.isEmpty()) {
                return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(List.of());
            }
        }
        Map<String, Usuario> usersById = new HashMap<>();
        for (Usuario usuario : usuarios.findAllById(distinctIds)) {
            usersById.put(usuario.getId(), usuario);
        }
        List<AuthenticatedUserResponse> identities = distinctIds.stream()
                .map(usersById::get)
                .filter(java.util.Objects::nonNull)
                .map(this::toAuthenticatedUser)
                .toList();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(identities);
    }

    private ResponseEntity<CurrentUserResponse> authenticatedUser(Usuario usuario) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(new CurrentUserResponse(
                        usuario.getId(), usuario.getCorreo(), usuario.getNombre(), normalizeRole(usuario.getRole()),
                        usuario.isActivo(), usuario.isVerificado(), usuario.getFechaRegistro(),
                        usuario.getTelefono(), usuario.getServicioAsignado(),
                        StringUtils.hasText(usuario.getPasswordHash()), usuario.isGoogleLinked()));
    }

    private AuthenticatedUserResponse toAuthenticatedUser(Usuario usuario) {
        return new AuthenticatedUserResponse(
                usuario.getId(), usuario.getCorreo(), usuario.getNombre(), normalizeRole(usuario.getRole()),
                usuario.isActivo(), usuario.isVerificado(), usuario.getFechaRegistro(), usuario.getTelefono(),
                usuario.getServicioAsignado());
    }

    private UserDetails validPrincipal(String authorization) {
        if (authorization == null || !authorization.startsWith("Bearer ")) {
            return null;
        }
        try {
            String token = authorization.substring(7);
            UserDetails principal = userDetailsService.loadUserByUsername(jwtService.extractUsername(token));
            return principal.isEnabled() && principal.isAccountNonLocked()
                    && jwtService.isTokenValid(token, principal)
                    && userSessions.isActive(jwtService.extractSessionId(token)) ? principal : null;
        } catch (JwtException | IllegalArgumentException | UsernameNotFoundException exception) {
            return null;
        }
    }

    private boolean mayReadOperationalContacts(UserDetails principal) {
        return isGlobalAdministrator(principal) || transportServiceScope(principal) != null;
    }

    private boolean mayReadTransportDirectory(UserDetails principal) {
        return isGlobalAdministrator(principal) || transportServiceScope(principal) != null;
    }

    private String transportServiceScope(UserDetails principal) {
        return usuarios.findByCorreoIgnoreCase(principal.getUsername())
                .map(usuario -> {
                    String role = normalizeRole(usuario.getRole());
                    if (Usuario.ROLE_MODERATOR.equals(role)
                            && isTransportService(usuario.getServicioAsignado())) {
                        return usuario.getServicioAsignado().trim().toUpperCase(Locale.ROOT);
                    }
                    if (Usuario.ROLE_CONDUCTOR.equals(role)) {
                        String service = globalOperations.transportServiceForUser(usuario.getId());
                        return isTransportService(service) ? service : null;
                    }
                    return null;
                })
                .orElse(null);
    }

    private static boolean isGlobalAdministrator(UserDetails principal) {
        return principal.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .anyMatch(Usuario.ROLE_ADMIN::equals);
    }

    private static boolean isTransportService(String service) {
        return service != null && TRANSPORT_SERVICES.contains(service.trim().toUpperCase(Locale.ROOT));
    }

    private static String normalizeRole(String role) {
        String normalized = role == null ? Usuario.ROLE_USER : role;
        return normalized.startsWith("ROLE_") ? normalized : "ROLE_" + normalized;
    }

    private <T> ResponseEntity<T> unauthorized() {
        return ResponseEntity.status(401)
                .cacheControl(CacheControl.noStore())
                .build();
    }

    public record AuthenticatedUserResponse(
            String id,
            String email,
            String name,
            String role,
            boolean active,
            boolean verified,
            java.time.LocalDateTime registeredAt,
            String phone,
            String serviceAssignment) {
    }

    public record CurrentUserResponse(
            String id,
            String email,
            String name,
            String role,
            boolean active,
            boolean verified,
            java.time.LocalDateTime registeredAt,
            String phone,
            String serviceAssignment,
            boolean hasPassword,
            boolean googleLinked) {
    }

    public record TransferRecipientResponse(String id, String name) {
    }

    public record TransferRecipientError(String message) {
    }

    public record AdministrativeContact(String id, String email, String role) {
    }

    public record TransportIdentity(
            String id, String email, String name, String role, String serviceAssignment,
            boolean active, boolean verified, java.time.LocalDateTime registeredAt, String phone) {
    }
}
