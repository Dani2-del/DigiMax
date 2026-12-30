package com.Servicio.Acceso.web;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.mongodb.MongoException;
import com.Servicio.Acceso.model.Usuario;
import com.Servicio.Acceso.repository.UsuarioRepository;
import com.Servicio.Acceso.service.GlobalOperationsService;
import com.Servicio.Acceso.service.UserSessionService;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

@RestController
@RequestMapping("/api/admin/users")
public class AdminUsersController {

    private static final Logger LOGGER = LoggerFactory.getLogger(AdminUsersController.class);
    private static final int MAX_PAGE_SIZE = 100;
    private static final Set<String> ALLOWED_ROLES = Set.of(
            Usuario.ROLE_USER, Usuario.ROLE_ADMIN, Usuario.ROLE_CONDUCTOR, Usuario.ROLE_MODERATOR);
    private static final Set<String> MODERATOR_SERVICES = Set.of(
            "TRANSCARIBE", "TRANSMILENIO", "TRANSMETRO", "RECARGAS_MOVIL", "BILLETERA", "STREAMING");
    private static final Set<String> TRANSPORT_SERVICES = Set.of(
            "TRANSCARIBE", "TRANSMILENIO", "TRANSMETRO");

    private final MongoTemplate mongoTemplate;
    private final UsuarioRepository usuarios;
    private final GlobalOperationsService globalOperations;
    private final UserSessionService sessions;

    public AdminUsersController(
            MongoTemplate mongoTemplate, UsuarioRepository usuarios, GlobalOperationsService globalOperations,
            UserSessionService sessions) {
        this.mongoTemplate = mongoTemplate;
        this.usuarios = usuarios;
        this.globalOperations = globalOperations;
        this.sessions = sessions;
    }

    @GetMapping
    public ResponseEntity<UserPage> listUsers(
            @AuthenticationPrincipal UserDetails administrator,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size,
            @RequestParam(defaultValue = "") String search,
            @RequestParam(defaultValue = "") String role,
            @RequestParam(required = false) Boolean active,
            @RequestParam(required = false) Boolean verified,
            @RequestParam(required = false) LocalDate registeredFrom,
            @RequestParam(required = false) LocalDate registeredTo,
            @RequestParam(defaultValue = "name") String sort) {
        if (page < 0 || size < 1 || size > MAX_PAGE_SIZE
                || (!role.isBlank() && !ALLOWED_ROLES.contains(role))
                || (!"name".equals(sort) && !"recent".equals(sort))
                || (registeredFrom != null && registeredTo != null
                        && registeredFrom.isAfter(registeredTo))) {
            return ResponseEntity.badRequest().build();
        }

        Query filter = new Query();
        String normalizedSearch = search.trim();
        if (!normalizedSearch.isEmpty()) {
            String literalSearch = Pattern.quote(normalizedSearch);
            filter.addCriteria(new Criteria().orOperator(
                    Criteria.where("nombre").regex(literalSearch, "i"),
                    Criteria.where("correo").regex(literalSearch, "i")));
        }
        if (!role.isBlank()) {
            filter.addCriteria(Criteria.where("role").is(role));
        }
        if (active != null) {
            filter.addCriteria(Criteria.where("activo").is(active));
        }
        if (verified != null) {
            filter.addCriteria(Criteria.where("verificado").is(verified));
        }
        if (registeredFrom != null || registeredTo != null) {
            Criteria dateRange = Criteria.where("fechaRegistro");
            if (registeredFrom != null) {
                dateRange.gte(registeredFrom.atStartOfDay());
            }
            if (registeredTo != null) {
                dateRange.lt(registeredTo.plusDays(1).atStartOfDay());
            }
            filter.addCriteria(dateRange);
        }
        List<String> scopedUserIds = moderatorServiceUserIds(administrator);
        if (scopedUserIds != null) {
            filter.addCriteria(Criteria.where("_id").in(scopedUserIds));
        }

        long total = mongoTemplate.count(filter, Usuario.class);
        Sort resultSort = "recent".equals(sort)
                ? Sort.by(Sort.Direction.DESC, "fechaRegistro").and(Sort.by(Sort.Direction.ASC, "id"))
                : Sort.by(Sort.Direction.ASC, "nombre").and(Sort.by(Sort.Direction.ASC, "id"));
        Query pageQuery = Query.of(filter)
                .with(resultSort)
                .skip((long) page * size)
                .limit(size);
        List<UserSummary> content = mongoTemplate.find(pageQuery, Usuario.class).stream()
                .map(AdminUsersController::toSummary)
                .toList();
        int pages = total == 0 ? 0 : (int) Math.ceil((double) total / size);

        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(new UserPage(content, total, pages, page, size));
    }

    @GetMapping("/directory")
    public ResponseEntity<List<UserSummary>> userDirectory(
            @AuthenticationPrincipal UserDetails administrator) {
        Query query = new Query().with(Sort.by(Sort.Direction.ASC, "nombre")
                .and(Sort.by(Sort.Direction.ASC, "id")));
        List<String> scopedUserIds = moderatorServiceUserIds(administrator);
        if (scopedUserIds != null) {
            query.addCriteria(Criteria.where("_id").in(scopedUserIds));
        }
        List<UserSummary> users = mongoTemplate.find(query, Usuario.class)
                .stream()
                .map(AdminUsersController::toSummary)
                .toList();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(users);
    }

    @PostMapping("/recargas")
    public ResponseEntity<UserPage> listRechargeUsers(
            @RequestBody UserSearchRequest request,
            @AuthenticationPrincipal UserDetails administrator) {
        if (!canManageRechargeUsers(administrator)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).cacheControl(CacheControl.noStore()).build();
        }
        String role = request.role() == null ? "" : request.role();
        int page = request.page() == null ? 0 : request.page();
        int size = request.size() == null ? 20 : request.size();
        String sort = request.sort() == null ? "name" : request.sort();
        String search = request.search() == null ? "" : request.search().trim();
        Set<String> visibleRoles = Set.of(Usuario.ROLE_USER, Usuario.ROLE_MODERATOR);
        if (page < 0 || size < 1 || size > MAX_PAGE_SIZE
                || (!role.isBlank() && !visibleRoles.contains(role))
                || (!"name".equals(sort) && !"recent".equals(sort))
                || (request.registeredFrom() != null && request.registeredTo() != null
                        && request.registeredFrom().isAfter(request.registeredTo()))) {
            return ResponseEntity.badRequest().cacheControl(CacheControl.noStore()).build();
        }

        List<String> userIds;
        try {
            userIds = globalOperations.mobileRechargeUserIds();
        } catch (MongoException exception) {
            LOGGER.error("No se pudieron consultar las cuentas con actividad en Recargas móviles.", exception);
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .cacheControl(CacheControl.noStore()).build();
        }
        if (userIds.isEmpty()) {
            return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                    .body(new UserPage(List.of(), 0, 0, page, size));
        }

        List<Criteria> criteria = new ArrayList<>();
        criteria.add(Criteria.where("_id").in(userIds));
        criteria.add(role.isBlank()
                ? Criteria.where("role").in(visibleRoles)
                : Criteria.where("role").is(role));
        criteria.add(new Criteria().orOperator(
                Criteria.where("role").is(Usuario.ROLE_USER),
                new Criteria().andOperator(
                        Criteria.where("role").is(Usuario.ROLE_MODERATOR),
                        Criteria.where("servicioAsignado").is("RECARGAS_MOVIL"))));
        if (!search.isBlank()) {
            String literalSearch = Pattern.quote(search);
            criteria.add(new Criteria().orOperator(
                    Criteria.where("nombre").regex(literalSearch, "i"),
                    Criteria.where("correo").regex(literalSearch, "i")));
        }
        if (request.active() != null) {
            criteria.add(Criteria.where("activo").is(request.active()));
        }
        if (request.verified() != null) {
            criteria.add(Criteria.where("verificado").is(request.verified()));
        }
        if (request.registeredFrom() != null || request.registeredTo() != null) {
            Criteria dateRange = Criteria.where("fechaRegistro");
            if (request.registeredFrom() != null) {
                dateRange.gte(request.registeredFrom().atStartOfDay());
            }
            if (request.registeredTo() != null) {
                dateRange.lt(request.registeredTo().plusDays(1).atStartOfDay());
            }
            criteria.add(dateRange);
        }
        Query filter = new Query(new Criteria().andOperator(criteria.toArray(Criteria[]::new)));

        long total = mongoTemplate.count(filter, Usuario.class);
        int totalPages = total == 0 ? 0 : (int) Math.ceil((double) total / size);
        Sort resultSort = "recent".equals(sort)
                ? Sort.by(Sort.Direction.DESC, "fechaRegistro").and(Sort.by(Sort.Direction.ASC, "id"))
                : Sort.by(Sort.Direction.ASC, "nombre").and(Sort.by(Sort.Direction.ASC, "id"));
        List<UserSummary> content = totalPages == 0 || page >= totalPages
                ? List.of()
                : mongoTemplate.find(Query.of(filter)
                                .with(PageRequest.of(page, size, resultSort)), Usuario.class)
                        .stream()
                        .map(AdminUsersController::toSummary)
                        .toList();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new UserPage(content, total, totalPages, page, size));
    }

    @GetMapping("/{id}")
    public ResponseEntity<UserSummary> getUser(
            @PathVariable String id,
            @AuthenticationPrincipal UserDetails administrator) {
        return usuarios.findById(id)
                .filter(user -> canReadUser(administrator, user))
                .map(AdminUsersController::toSummary)
                .map(user -> ResponseEntity.ok()
                        .cacheControl(CacheControl.noStore())
                        .body(user))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @GetMapping("/by-email")
    public ResponseEntity<UserSummary> getUserByEmail(
            @RequestParam String email,
            @AuthenticationPrincipal UserDetails administrator) {
        if (!StringUtils.hasText(email)) {
            return ResponseEntity.badRequest().build();
        }
        return usuarios.findByCorreoIgnoreCase(email.trim())
                .filter(user -> canReadUser(administrator, user))
                .map(AdminUsersController::toSummary)
                .map(user -> ResponseEntity.ok()
                        .cacheControl(CacheControl.noStore())
                        .body(user))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @PatchMapping("/{id}")
    public ResponseEntity<?> updateUser(
            @PathVariable String id,
            @Valid @RequestBody UpdateUserRequest request,
            @AuthenticationPrincipal UserDetails administrator) {
        return updateUserIdentity(id, request, administrator);
    }

    @PatchMapping("/recargas/{id}")
    public ResponseEntity<?> updateRechargeUser(
            @PathVariable String id,
            @Valid @RequestBody UpdateUserRequest request,
            @AuthenticationPrincipal UserDetails administrator) {
        if (Usuario.ROLE_CONDUCTOR.equals(request.role())) {
            return ResponseEntity.badRequest()
                    .body(new ErrorResponse("El rol de conductor no se administra desde Recargas móviles."));
        }
        if (!Set.of(Usuario.ROLE_USER, Usuario.ROLE_MODERATOR).contains(request.role())) {
            return ResponseEntity.badRequest()
                    .body(new ErrorResponse("Desde Recargas solo puedes asignar Usuario o Moderador."));
        }
        if (!canManageRechargeUsers(administrator)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(new ErrorResponse("No tienes permiso para gestionar usuarios de Recargas móviles."));
        }
        try {
            if (!globalOperations.hasMobileRechargeActivity(id)) {
                return ResponseEntity.notFound().build();
            }
        } catch (MongoException exception) {
            LOGGER.error("No se pudo verificar la actividad de Recargas para el usuario {}.", id, exception);
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(new ErrorResponse("No se pudo verificar la actividad de la cuenta."));
        }
        Usuario target = usuarios.findById(id).orElse(null);
        if (target == null) {
            return ResponseEntity.notFound().build();
        }
        if (!Usuario.ROLE_USER.equals(target.getRole())
                && !(Usuario.ROLE_MODERATOR.equals(target.getRole())
                        && "RECARGAS_MOVIL".equals(target.getServicioAsignado()))) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(new ErrorResponse("Solo puedes gestionar usuarios y moderadores de Recargas móviles."));
        }
        UpdateUserRequest rechargeRequest = new UpdateUserRequest(
                request.name(),
                request.email(),
                request.role(),
                request.active(),
                Usuario.ROLE_MODERATOR.equals(request.role()) ? "RECARGAS_MOVIL" : null);
        return updateUserIdentity(id, rechargeRequest, administrator);
    }

    private ResponseEntity<?> updateUserIdentity(
            String id,
            UpdateUserRequest request,
            UserDetails administrator) {
        if (!ALLOWED_ROLES.contains(request.role())) {
            return ResponseEntity.badRequest().body(new ErrorResponse("El rol seleccionado no es válido."));
        }
        Usuario usuario = usuarios.findById(id).orElse(null);
        if (usuario == null) {
            return ResponseEntity.notFound().build();
        }
        boolean globalAdministrator = hasCurrentRole(administrator, Usuario.ROLE_ADMIN);
        boolean moderator = hasCurrentRole(administrator, Usuario.ROLE_MODERATOR);
        if (!globalAdministrator && !moderator) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(new ErrorResponse("No tienes permiso para modificar esta cuenta."));
        }

        Usuario requestingUser = null;
        String moderatorService = null;
        boolean recargasModerator = false;
        boolean walletModerator = false;
        if (!globalAdministrator) {
            requestingUser = usuarios.findByCorreoIgnoreCase(administrator.getUsername()).orElse(null);
            moderatorService = requestingUser == null ? null : requestingUser.getServicioAsignado();
            if (requestingUser == null
                    || !Usuario.ROLE_MODERATOR.equals(requestingUser.getRole())
                    || !StringUtils.hasText(moderatorService)
                    || Objects.equals(requestingUser.getId(), usuario.getId())
                    || Usuario.ROLE_ADMIN.equals(usuario.getRole())
                    || (!TRANSPORT_SERVICES.contains(moderatorService)
                            && !"RECARGAS_MOVIL".equals(moderatorService)
                            && !"BILLETERA".equals(moderatorService))
                    || (Usuario.ROLE_MODERATOR.equals(usuario.getRole())
                        && !moderatorService.equals(usuario.getServicioAsignado()))) {
                return ResponseEntity.status(HttpStatus.FORBIDDEN)
                        .body(new ErrorResponse("Solo puedes cambiar roles dentro del servicio que administras."));
            }
            recargasModerator = "RECARGAS_MOVIL".equals(moderatorService);
            walletModerator = "BILLETERA".equals(moderatorService);
            if (recargasModerator) {
                boolean targetBelongsToAnotherService = !Usuario.ROLE_USER.equals(usuario.getRole())
                        && !(Usuario.ROLE_MODERATOR.equals(usuario.getRole())
                                && "RECARGAS_MOVIL".equals(usuario.getServicioAsignado()));
                if (targetBelongsToAnotherService) {
                    return ResponseEntity.status(HttpStatus.FORBIDDEN)
                            .body(new ErrorResponse("La cuenta no pertenece al ámbito de Recargas móviles."));
                }
                try {
                    if (!globalOperations.hasMobileRechargeActivity(usuario.getId())) {
                        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                                .body(new ErrorResponse("La cuenta no tiene actividad en Recargas móviles."));
                    }
                } catch (MongoException exception) {
                    LOGGER.error("No se pudo verificar la actividad de Recargas para el usuario {}.",
                            usuario.getId(), exception);
                    return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                            .body(new ErrorResponse("No se pudo verificar la actividad de la cuenta."));
                }
            }
            if (walletModerator) {
                boolean targetBelongsToWallet = Usuario.ROLE_USER.equals(usuario.getRole())
                        || (Usuario.ROLE_MODERATOR.equals(usuario.getRole())
                                && "BILLETERA".equals(usuario.getServicioAsignado()));
                if (!targetBelongsToWallet) {
                    return ResponseEntity.status(HttpStatus.FORBIDDEN)
                            .body(new ErrorResponse("Solo puedes gestionar usuarios de Billetera."));
                }
                try {
                    if (!globalOperations.hasWalletAccount(usuario.getId())) {
                        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                                .body(new ErrorResponse("La cuenta no tiene una billetera asociada."));
                    }
                } catch (MongoException exception) {
                    LOGGER.error("No se pudo verificar la billetera del usuario {}.", usuario.getId(), exception);
                    return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                            .body(new ErrorResponse("No se pudo verificar la cuenta de Billetera."));
                }
            }
            if (TRANSPORT_SERVICES.contains(moderatorService)) {
                try {
                    if (!globalOperations.hasTransportProfile(usuario.getId(), moderatorService)) {
                        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                                .body(new ErrorResponse("La cuenta no pertenece a tu sistema de Transporte."));
                    }
                } catch (MongoException exception) {
                    LOGGER.error("No se pudo verificar el perfil de Transporte del usuario {}.",
                            usuario.getId(), exception);
                    return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                            .body(new ErrorResponse("No se pudo verificar el perfil de Transporte."));
                }
            }
            Set<String> moderatorRoles = recargasModerator || walletModerator
                    ? Set.of(Usuario.ROLE_USER, Usuario.ROLE_MODERATOR)
                    : Set.of(Usuario.ROLE_USER, Usuario.ROLE_CONDUCTOR, Usuario.ROLE_MODERATOR);
            if (!moderatorRoles.contains(request.role())
                    || !request.name().trim().equals(usuario.getNombre())
                    || !request.email().trim().equalsIgnoreCase(usuario.getCorreo())
                    || !request.active().equals(usuario.isActivo())) {
                return ResponseEntity.status(HttpStatus.FORBIDDEN)
                        .body(new ErrorResponse("Los moderadores solo pueden cambiar el rol de usuarios de su servicio."));
            }
            if (Usuario.ROLE_MODERATOR.equals(request.role())
                    && !moderatorService.equalsIgnoreCase(request.serviceAssignment())) {
                return ResponseEntity.status(HttpStatus.FORBIDDEN)
                        .body(new ErrorResponse("Solo puedes asignar moderadores a tu servicio."));
            }
        }

        String serviceAssignment = StringUtils.hasText(request.serviceAssignment())
                ? request.serviceAssignment().trim().toUpperCase(Locale.ROOT)
                : usuario.getServicioAsignado();
        if (Usuario.ROLE_MODERATOR.equals(request.role())
                && (!StringUtils.hasText(serviceAssignment) || !MODERATOR_SERVICES.contains(serviceAssignment))) {
            return ResponseEntity.badRequest()
                    .body(new ErrorResponse("Selecciona un servicio válido para el moderador."));
        }

        String normalizedEmail = request.email().trim().toLowerCase(Locale.ROOT);
        boolean editingSelf = globalAdministrator
                && usuario.getCorreo().equalsIgnoreCase(administrator.getUsername());
        if (editingSelf && (!Usuario.ROLE_ADMIN.equals(request.role()) || !request.active())) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(new ErrorResponse("No puedes quitarte a ti mismo el acceso de administrador."));
        }
        if (usuarios.findByCorreoIgnoreCase(normalizedEmail)
                .filter(existing -> !existing.getId().equals(usuario.getId())).isPresent()) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(new ErrorResponse("Ese correo ya está asociado a otra cuenta."));
        }

        boolean identityChanged = !request.name().trim().equals(usuario.getNombre())
                || !normalizedEmail.equalsIgnoreCase(usuario.getCorreo())
                || !request.role().equals(usuario.getRole())
                || request.active() != usuario.isActivo()
                || !Objects.equals(Usuario.ROLE_MODERATOR.equals(request.role()) ? serviceAssignment : null,
                        Usuario.ROLE_MODERATOR.equals(usuario.getRole()) ? usuario.getServicioAsignado() : null);
        if (identityChanged) {
            sessions.revokeAll(usuario.getId(), null);
        }

        usuario.setNombre(request.name().trim());
        usuario.setCorreo(normalizedEmail);
        usuario.setRole(request.role());
        usuario.setActivo(request.active());
        usuario.setServicioAsignado(Usuario.ROLE_MODERATOR.equals(request.role())
                ? serviceAssignment : null);
        try {
            return ResponseEntity.ok()
                    .cacheControl(CacheControl.noStore())
                    .body(toSummary(usuarios.save(usuario)));
        } catch (DuplicateKeyException exception) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(new ErrorResponse("Ese correo ya está asociado a otra cuenta."));
        }
    }

    private static boolean hasAuthority(UserDetails user, String authority) {
        return user != null && user.getAuthorities().stream()
                .anyMatch(granted -> authority.equals(granted.getAuthority()));
    }

    private List<String> moderatorServiceUserIds(UserDetails administrator) {
        if (hasCurrentRole(administrator, Usuario.ROLE_ADMIN)) {
            return null;
        }
        String service = currentModeratorService(administrator);
        return service == null ? List.of() : globalOperations.userIdsForService(service);
    }

    private boolean canReadUser(UserDetails administrator, Usuario target) {
        if (target == null) {
            return false;
        }
        if (hasCurrentRole(administrator, Usuario.ROLE_ADMIN)) {
            return true;
        }
        String service = currentModeratorService(administrator);
        return service != null && globalOperations.hasUserInService(target.getId(), service);
    }

    private String currentModeratorService(UserDetails administrator) {
        if (!hasCurrentRole(administrator, Usuario.ROLE_MODERATOR)) {
            return null;
        }
        return usuarios.findByCorreoIgnoreCase(administrator.getUsername())
                .filter(user -> Usuario.ROLE_MODERATOR.equals(normalizeRole(user.getRole())))
                .map(Usuario::getServicioAsignado)
                .filter(StringUtils::hasText)
                .map(service -> service.trim().toUpperCase(Locale.ROOT))
                .filter(service -> MODERATOR_SERVICES.contains(service))
                .orElse(null);
    }

    private boolean canManageRechargeUsers(UserDetails administrator) {
        if (administrator == null) {
            return false;
        }
        if (hasAuthority(administrator, Usuario.ROLE_ADMIN)) {
            return true;
        }
        return usuarios.findByCorreoIgnoreCase(administrator.getUsername())
                .map(user -> {
                    String role = normalizeRole(user.getRole());
                    return Usuario.ROLE_ADMIN.equals(role)
                            || (Usuario.ROLE_MODERATOR.equals(role)
                                    && "RECARGAS_MOVIL".equals(user.getServicioAsignado()));
                })
                .orElse(false);
    }

    private boolean hasCurrentRole(UserDetails administrator, String expectedRole) {
        if (administrator == null) {
            return false;
        }
        if (hasAuthority(administrator, Usuario.ROLE_ADMIN)) {
            return Usuario.ROLE_ADMIN.equals(expectedRole);
        }
        if (hasAuthority(administrator, Usuario.ROLE_MODERATOR)) {
            return Usuario.ROLE_MODERATOR.equals(expectedRole);
        }
        return usuarios.findByCorreoIgnoreCase(administrator.getUsername())
                        .map(user -> expectedRole.equals(normalizeRole(user.getRole())))
                        .orElse(false);
    }

    private static String normalizeRole(String role) {
        if (!StringUtils.hasText(role)) {
            return Usuario.ROLE_USER;
        }
        return role.startsWith("ROLE_") ? role : "ROLE_" + role;
    }

    private static UserSummary toSummary(Usuario usuario) {
        String role = StringUtils.hasText(usuario.getRole()) ? usuario.getRole() : Usuario.ROLE_USER;
        if (!role.startsWith("ROLE_")) {
            role = "ROLE_" + role;
        }
        return new UserSummary(usuario.getId(), usuario.getNombre(), usuario.getCorreo(), role,
                usuario.isActivo(), usuario.isVerificado(), usuario.getFechaRegistro(), usuario.getTelefono(),
                usuario.getServicioAsignado());
    }

    public record UserSummary(
            String id,
            String name,
            String email,
            String role,
            boolean active,
            boolean verified,
            LocalDateTime registeredAt,
            String phone,
            String serviceAssignment) {
    }

    public record UserPage(List<UserSummary> content, long totalElements, int totalPages, int page, int size) {
    }

    public record UserSearchRequest(
            String search,
            String role,
            Boolean active,
            Boolean verified,
            LocalDate registeredFrom,
            LocalDate registeredTo,
            Integer page,
            Integer size,
            String sort) {
    }

    public record UpdateUserRequest(
            @NotBlank String name,
            @NotBlank @Email String email,
            @NotBlank String role,
            @NotNull Boolean active,
            String serviceAssignment) {
    }

    public record ErrorResponse(String message) {
    }
}
