package com.Servicio.Acceso.web;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Base64;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.Set;
import java.util.stream.StreamSupport;
import java.util.regex.Pattern;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;

import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import com.Servicio.Acceso.model.AdminAuditEvent;
import com.Servicio.Acceso.model.Usuario;
import com.Servicio.Acceso.repository.AdminAuditEventRepository;
import com.Servicio.Acceso.repository.UsuarioRepository;
import com.Servicio.Acceso.security.JwtCookieService;
import com.Servicio.Acceso.service.CommunicationsClient;
import com.Servicio.Acceso.service.EmailService;
import com.Servicio.Acceso.service.AdminMessageBroadcastJobStore;
import com.Servicio.Acceso.service.AdminMessageBroadcastWorker;
import com.Servicio.Acceso.service.AdminMessageBroadcastWorker.BroadcastRecipient;
import com.Servicio.Acceso.service.UserSessionService;

import org.springframework.security.core.Authentication;
import org.slf4j.MDC;
import org.springframework.web.client.RestClientException;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.multipart.MultipartFile;

@Controller
@RequestMapping("/admin/global")
public class GlobalAdminController {

    private static final int PAGE_SIZE = 25;
    private static final long MAX_MESSAGE_IMAGE_BYTES = 2L * 1024 * 1024;
    private static final Set<String> ALLOWED_ROLES = Set.of(
            Usuario.ROLE_USER, Usuario.ROLE_ADMIN, Usuario.ROLE_MODERATOR, Usuario.ROLE_CONDUCTOR);
    private static final Set<String> MODERATOR_SERVICES = Set.of(
            "TRANSCARIBE", "TRANSMILENIO", "TRANSMETRO", "RECARGAS_MOVIL", "BILLETERA", "STREAMING");

    private final UsuarioRepository usuarios;
    private final AdminAuditEventRepository auditEvents;
    private final MongoTemplate mongoTemplate;
    private final CommunicationsClient communicationsClient;
    private final EmailService emailService;
    private final JwtCookieService jwtCookieService;
    private final AdminMessageBroadcastJobStore broadcastJobs;
    private final AdminMessageBroadcastWorker broadcastWorker;
    private final UserSessionService sessions;

    public GlobalAdminController(
            UsuarioRepository usuarios,
            AdminAuditEventRepository auditEvents,
            MongoTemplate mongoTemplate,
            CommunicationsClient communicationsClient,
            EmailService emailService,
            JwtCookieService jwtCookieService,
            AdminMessageBroadcastJobStore broadcastJobs,
            AdminMessageBroadcastWorker broadcastWorker,
            UserSessionService sessions) {
        this.usuarios = usuarios;
        this.auditEvents = auditEvents;
        this.mongoTemplate = mongoTemplate;
        this.communicationsClient = communicationsClient;
        this.emailService = emailService;
        this.jwtCookieService = jwtCookieService;
        this.broadcastJobs = broadcastJobs;
        this.broadcastWorker = broadcastWorker;
        this.sessions = sessions;
    }

    @GetMapping
    public String dashboard(Model model, Authentication authentication) {
        model.addAttribute("totalUsuarios", usuarios.count());
        model.addAttribute("usuariosActivos", usuarios.countByActivoTrue());
        model.addAttribute("usuariosNoVerificados", usuarios.countByVerificadoFalse());
        model.addAttribute("totalAdministradores", usuarios.countByRole(Usuario.ROLE_ADMIN));
        model.addAttribute("totalModeradores", usuarios.countByRole(Usuario.ROLE_MODERATOR));
        model.addAttribute("administrador", authentication.getName());
        model.addAttribute("auditoriaReciente", auditEvents.findTop8ByOrderByCreatedAtDesc());
        return "admin/global-dashboard";
    }

    @GetMapping("/modelo-predictivo")
    public String modeloPredictivo(Model model) {
        org.bson.Document metricas = mongoTemplate.findOne(new Query(), org.bson.Document.class, "modelo_metricas");
        Object horizonte = metricas == null ? null : metricas.get("horizonte_dias");
        if (!(horizonte instanceof Number numeroHorizonte) || numeroHorizonte.intValue() != 30) {
            // No presentar metricas antiguas de siete dias bajo el rotulo mensual.
            metricas = null;
        }
        model.addAttribute("metricas", metricas);

        String coleccion = "predicciones_recarga";
        long alto = mongoTemplate.count(Query.query(Criteria.where("nivel_riesgo").is("Alto")), coleccion);
        long medio = mongoTemplate.count(Query.query(Criteria.where("nivel_riesgo").is("Medio")), coleccion);
        long bajo = mongoTemplate.count(Query.query(Criteria.where("nivel_riesgo").is("Bajo")), coleccion);
        model.addAttribute("conteoAlto", alto);
        model.addAttribute("conteoMedio", medio);
        model.addAttribute("conteoBajo", bajo);
        model.addAttribute("total", alto + medio + bajo);
        model.addAttribute("donutStyle", estiloDonutRiesgo(alto, medio, bajo));
        List<Map<String, Object>> barras = barrasPrecisionTop(metricas);
        model.addAttribute("barrasPrecisionTop", barras);
        model.addAttribute("estiloBarrasPrecisionTop", estiloBarras(barras));


        org.bson.Document referencia = mongoTemplate.findOne(new Query(), org.bson.Document.class, coleccion);
        model.addAttribute("semanaReferencia",
                referencia == null ? null : referencia.getString("semana_referencia"));

        return "admin/global-modelo-predictivo";
    }

    private static String estiloDonutRiesgo(long alto, long medio, long bajo) {
        long total = alto + medio + bajo;
        if (total == 0) {
            return "background: conic-gradient(#e9eef3 0% 100%)";
        }
        double a = alto * 100.0 / total;
        double m = medio * 100.0 / total;
        return String.format(Locale.US,
                "background: conic-gradient(#c2410c 0%% %.2f%%, #d97706 %.2f%% %.2f%%, #94a3b8 %.2f%% 100%%)",
                a, a, a + m, a + m);
    }

    private static List<Map<String, Object>> barrasPrecisionTop(org.bson.Document metricas) {
        double topCinco = numero(metricas, "precision_top_5") * 100.0;
        double topDiez = numero(metricas, "precision_top_10") * 100.0;
        double maximo = Math.max(Math.max(topCinco, topDiez), 0.0001);
        List<Map<String, Object>> barras = new ArrayList<>();
        barras.add(barraPorcentaje("Top 5 %", topCinco, topCinco / maximo * 100));
        barras.add(barraPorcentaje("Top 10 %", topDiez, topDiez / maximo * 100));
        return barras;
    }

    private static String estiloBarras(List<Map<String, Object>> barras) {
        return "--f1-modelo:" + barras.get(0).get("porcentaje")
                + "%;--f1-base:" + barras.get(1).get("porcentaje") + "%";
    }

    private static Map<String, Object> barraPorcentaje(String etiqueta, double valor, double porcentaje) {
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("etiqueta", etiqueta);
        b.put("valor", String.format(Locale.US, "%.1f%%", valor));
        b.put("porcentaje", String.format(Locale.US, "%.2f", porcentaje));
        return b;
    }

    private static double numero(org.bson.Document doc, String clave) {
        if (doc == null) {
            return 0.0;
        }
        Object v = doc.get(clave);
        return v instanceof Number n ? n.doubleValue() : 0.0;
    }

    @GetMapping("/usuarios")
    public String usuarios(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "") String search,
            @RequestParam(defaultValue = "") String role,
            @RequestParam(defaultValue = "") String active,
            @RequestParam(defaultValue = "") String verified,
            Model model) {
        String normalizedSearch = search.trim();
        String normalizedRole = role.trim();
        String normalizedActive = active.trim();
        String normalizedVerified = verified.trim();
        boolean validFilters = (normalizedRole.isEmpty() || ALLOWED_ROLES.contains(normalizedRole))
                && (normalizedActive.isEmpty() || Set.of("true", "false").contains(normalizedActive))
                && (normalizedVerified.isEmpty() || Set.of("true", "false").contains(normalizedVerified));
        Query filter = new Query();
        if (!normalizedSearch.isBlank()) {
            String literalSearch = Pattern.quote(normalizedSearch);
            filter.addCriteria(new Criteria().orOperator(
                    Criteria.where("nombre").regex(literalSearch, "i"),
                    Criteria.where("correo").regex(literalSearch, "i")));
        }
        if (!normalizedRole.isEmpty() && ALLOWED_ROLES.contains(normalizedRole)) {
            filter.addCriteria(Criteria.where("role").is(normalizedRole));
        }
        if (Set.of("true", "false").contains(normalizedActive)) {
            filter.addCriteria(Criteria.where("activo").is(Boolean.valueOf(normalizedActive)));
        }
        if (Set.of("true", "false").contains(normalizedVerified)) {
            filter.addCriteria(Criteria.where("verificado").is(Boolean.valueOf(normalizedVerified)));
        }

        long totalElements = validFilters ? mongoTemplate.count(filter, Usuario.class) : 0;
        int totalPages = totalElements == 0 ? 0 : (int) Math.ceil((double) totalElements / PAGE_SIZE);
        int safePage = totalPages == 0 ? 0 : Math.min(Math.max(page, 0), totalPages - 1);
        List<Usuario> pageUsers = validFilters
                ? mongoTemplate.find(Query.of(filter)
                        .with(Sort.by(Sort.Direction.DESC, "fechaRegistro")
                                .and(Sort.by(Sort.Direction.DESC, "id")))
                        .skip((long) safePage * PAGE_SIZE)
                        .limit(PAGE_SIZE), Usuario.class)
                : List.of();

        model.addAttribute("usuarios", pageUsers.stream().map(UserRow::from).toList());
        model.addAttribute("currentPage", safePage);
        model.addAttribute("totalPages", totalPages);
        model.addAttribute("totalElements", totalElements);
        model.addAttribute("search", normalizedSearch);
        model.addAttribute("selectedRole", normalizedRole);
        model.addAttribute("selectedActive", normalizedActive);
        model.addAttribute("selectedVerified", normalizedVerified);
        if (!validFilters) {
            model.addAttribute("errorFiltro", "Uno de los filtros seleccionados no es válido.");
        }
        model.addAttribute("roles", List.of(
                Usuario.ROLE_USER, Usuario.ROLE_MODERATOR, Usuario.ROLE_ADMIN, Usuario.ROLE_CONDUCTOR));
        model.addAttribute("moderatorServices", List.of(
                new ModeratorService("TRANSCARIBE", "Transcaribe"),
                new ModeratorService("TRANSMILENIO", "TransMilenio"),
                new ModeratorService("TRANSMETRO", "Transmetro"),
                new ModeratorService("RECARGAS_MOVIL", "Paquetes y recargas"),
                new ModeratorService("BILLETERA", "Billetera universal"),
                new ModeratorService("STREAMING", "Servicios de streaming")));
        return "admin/global-usuarios";
    }

    @PostMapping("/usuarios/{id}")
    public String actualizarUsuario(
            @PathVariable String id,
            @RequestParam String nombre,
            @RequestParam String correo,
            @RequestParam String role,
            @RequestParam(defaultValue = "") String servicioAsignado,
            @RequestParam(defaultValue = "false") boolean activo,
            @RequestParam(defaultValue = "false") boolean primeraConfirmacion,
            @RequestParam(defaultValue = "false") boolean segundaConfirmacion,
            @RequestParam String motivo,
            Authentication authentication,
            RedirectAttributes redirectAttributes) {
        Usuario usuario = usuarios.findById(id).orElse(null);
        if (usuario == null) {
            redirectAttributes.addFlashAttribute("error", "No se encontró esa cuenta.");
            return "redirect:/admin/global/usuarios";
        }
        if (!primeraConfirmacion || !segundaConfirmacion) {
            redirectAttributes.addFlashAttribute("error",
                    "Debes confirmar dos veces antes de aplicar cambios administrativos.");
            return "redirect:/admin/global/usuarios";
        }
        if (!ALLOWED_ROLES.contains(role) || !StringUtils.hasText(nombre)
                || !StringUtils.hasText(correo) || !correo.contains("@")
                || !StringUtils.hasText(motivo)) {
            redirectAttributes.addFlashAttribute("error",
                    "Revisa el nombre, correo, rol y motivo antes de guardar.");
            return "redirect:/admin/global/usuarios";
        }
        String normalizedService = servicioAsignado.trim().toUpperCase(Locale.ROOT);
        if (Usuario.ROLE_MODERATOR.equals(role) && !MODERATOR_SERVICES.contains(normalizedService)) {
            redirectAttributes.addFlashAttribute("error",
                    "Selecciona el servicio que administrará esta cuenta moderadora.");
            return "redirect:/admin/global/usuarios";
        }
        if (Usuario.ROLE_CONDUCTOR.equals(usuario.getRole()) && Usuario.ROLE_MODERATOR.equals(role)) {
            redirectAttributes.addFlashAttribute("error",
                    "Promueve conductores desde el módulo de Transporte para validar su SITM.");
            return "redirect:/admin/global/usuarios";
        }

        boolean editingSelf = usuario.getCorreo().equalsIgnoreCase(authentication.getName());
        if (editingSelf && (!Usuario.ROLE_ADMIN.equals(role) || !activo)) {
            redirectAttributes.addFlashAttribute("error",
                    "No puedes quitarte a ti mismo el acceso de administrador.");
            return "redirect:/admin/global/usuarios";
        }
        String normalizedEmail = correo.trim().toLowerCase(Locale.ROOT);
        if (usuarios.findByCorreoIgnoreCase(normalizedEmail)
                .filter(existing -> !existing.getId().equals(id)).isPresent()) {
            redirectAttributes.addFlashAttribute("error", "Ese correo ya pertenece a otra cuenta.");
            return "redirect:/admin/global/usuarios";
        }

        String previous = String.format("nombre=%s, correo=%s, rol=%s, activo=%s",
                usuario.getNombre(), usuario.getCorreo(), usuario.getRole(), usuario.isActivo());
        String previousService = usuario.getServicioAsignado();
        String updatedService = Usuario.ROLE_MODERATOR.equals(role) ? normalizedService : null;
        String updated = String.format("nombre=%s, correo=%s, rol=%s, activo=%s, servicio=%s",
                nombre.trim(), normalizedEmail, role, activo, updatedService);
        boolean identityChanged = !nombre.trim().equals(usuario.getNombre())
                || !normalizedEmail.equalsIgnoreCase(usuario.getCorreo())
                || !role.equals(usuario.getRole()) || activo != usuario.isActivo()
                || !java.util.Objects.equals(updatedService, previousService);
        if (identityChanged) {
            sessions.revokeAll(usuario.getId(), null);
        }
        usuario.setNombre(nombre.trim());
        usuario.setCorreo(normalizedEmail);
        usuario.setRole(role);
        usuario.setActivo(activo);
        usuario.setServicioAsignado(updatedService);
        Usuario saved = usuarios.save(usuario);

        AdminAuditEvent event = new AdminAuditEvent();
        event.setAdministratorId(currentAdministratorId(authentication));
        event.setAdministratorEmail(authentication.getName());
        event.setAction("ACTUALIZAR_USUARIO");
        event.setCorrelationId(MDC.get("correlationId"));
        event.setTargetId(saved.getId());
        event.setDetails("Antes: " + previous + ", servicio=" + previousService
                + ". Después: " + updated + ". Motivo: " + motivo.trim());
        event.setCreatedAt(LocalDateTime.now());
        auditEvents.save(event);

        redirectAttributes.addFlashAttribute("mensaje", "Cambios de usuario guardados y auditados.");
        return "redirect:/admin/global/usuarios";
    }

    @GetMapping("/mensajes")
    public String historialMensajes(
            HttpServletRequest request,
            Model model) {
        String token = jwtCookieService.getJwtToken(request);
        if (!StringUtils.hasText(token)) {
            model.addAttribute("messages", List.of());
            model.addAttribute("totalMessages", 0L);
            model.addAttribute("historyUnavailable", true);
            return "admin/global-mensajes";
        }
        try {
            CommunicationsClient.HistoryResponse history = communicationsClient.history(token, 0);
            ZoneId zone = ZoneId.of("America/Bogota");
            model.addAttribute("messages", history.messages().stream()
                    .map(message -> new MessageHistoryRow(message.id(), message.recipientName(),
                            message.recipientId(), message.subject(), message.body(), message.hasImage(),
                            message.category(),
                            message.readAt() == null ? null : LocalDateTime.ofInstant(message.readAt(), zone),
                            message.createdAt() == null ? null : LocalDateTime.ofInstant(message.createdAt(), zone)))
                    .toList());
            model.addAttribute("totalMessages", history.total());
            model.addAttribute("historyUnavailable", false);
        } catch (RestClientException | IllegalStateException exception) {
            model.addAttribute("messages", List.of());
            model.addAttribute("totalMessages", 0L);
            model.addAttribute("historyUnavailable", true);
        }
        return "admin/global-mensajes";
    }

    @PostMapping("/mensajes/envio-masivo")
    @ResponseBody
    public ResponseEntity<BroadcastJobView> iniciarEnvioMasivo(
            @RequestParam String asunto,
            @RequestParam String mensaje,
            @RequestParam(defaultValue = "GENERAL") String categoria,
            @RequestParam(defaultValue = "ALL") String recipientMode,
            @RequestParam(name = "recipientIds", required = false) List<String> recipientIds,
            Authentication authentication,
            HttpServletRequest request) {
        String normalizedSubject = asunto == null ? "" : asunto.trim();
        String normalizedMessage = mensaje == null ? "" : mensaje.trim();
        if (normalizedSubject.isBlank() || normalizedSubject.length() > 120
                || normalizedMessage.isBlank() || normalizedMessage.length() > 3000) {
            return ResponseEntity.badRequest().build();
        }

        String token = jwtCookieService.getJwtToken(request);
        if (!StringUtils.hasText(token)) return ResponseEntity.status(401).build();

        String normalizedCategory = switch (categoria == null ? "GENERAL" : categoria.trim().toUpperCase(Locale.ROOT)) {
            case "IMPORTANTE" -> "IMPORTANTE";
            case "ACCION_REQUERIDA" -> "ACCION_REQUERIDA";
            default -> "GENERAL";
        };
        String normalizedMode = recipientMode == null ? "ALL" : recipientMode.trim().toUpperCase(Locale.ROOT);
        List<BroadcastRecipient> selectedRecipients = List.of();
        long total;
        if ("GROUP".equals(normalizedMode)) {
            List<String> selectedIds = recipientIds == null ? List.of() : recipientIds.stream()
                    .filter(StringUtils::hasText).map(String::trim).distinct().toList();
            if (selectedIds.size() < 2 || selectedIds.size() > 500) return ResponseEntity.badRequest().build();
            List<Usuario> activeRecipients = StreamSupport.stream(usuarios.findAllById(selectedIds).spliterator(), false)
                    .filter(Usuario::isActivo).toList();
            if (activeRecipients.size() != selectedIds.size()) return ResponseEntity.badRequest().build();
            selectedRecipients = activeRecipients.stream()
                    .map(user -> new BroadcastRecipient(user.getId(),
                            user.getNombre() == null || user.getNombre().isBlank() ? user.getCorreo() : user.getNombre(),
                            user.getCorreo()))
                    .toList();
            total = selectedRecipients.size();
        } else if ("ALL".equals(normalizedMode)) {
            if (recipientIds != null && recipientIds.stream().anyMatch(StringUtils::hasText)) {
                return ResponseEntity.badRequest().build();
            }
            total = usuarios.countByActivoTrue();
        } else {
            return ResponseEntity.badRequest().build();
        }
        String owner = authentication.getName();
        AdminMessageBroadcastJobStore.Job job = broadcastJobs.create(owner, total);
        if (total > 0) {
            if ("GROUP".equals(normalizedMode)) {
                broadcastWorker.sendToGroup(job.id(), token, normalizedSubject, normalizedMessage,
                        normalizedCategory, selectedRecipients);
            } else {
                broadcastWorker.sendToAll(job.id(), owner, token, normalizedSubject, normalizedMessage,
                        normalizedCategory);
            }
        }

        AdminAuditEvent event = new AdminAuditEvent();
        event.setAdministratorId(currentAdministratorId(authentication));
        event.setAdministratorEmail(owner);
        event.setAction("ENVIAR_MENSAJE_MASIVO");
        event.setCorrelationId(MDC.get("correlationId"));
        event.setTargetId("GROUP".equals(normalizedMode) ? "GRUPO_SELECCIONADO" : "TODOS_USUARIOS_ACTIVOS");
        event.setDetails("Inicio de envío " + ("GROUP".equals(normalizedMode) ? "a grupo" : "masivo")
                + "; destinatarios=" + total + "; asunto=" + normalizedSubject
                + "; categoría=" + normalizedCategory);
        event.setCreatedAt(LocalDateTime.now());
        auditEvents.save(event);

        return ResponseEntity.accepted().body(toBroadcastJobView(job));
    }

    @GetMapping("/mensajes/envio-masivo/{jobId}")
    @ResponseBody
    public ResponseEntity<BroadcastJobView> estadoEnvioMasivo(
            @PathVariable String jobId, Authentication authentication) {
        AdminMessageBroadcastJobStore.Job job = broadcastJobs.findOwned(jobId, authentication.getName());
        if (job == null) return ResponseEntity.<BroadcastJobView>notFound().build();
        return ResponseEntity.ok(toBroadcastJobView(job));
    }

    private static BroadcastJobView toBroadcastJobView(AdminMessageBroadcastJobStore.Job job) {
        return new BroadcastJobView(job.id(), job.total(), job.processed(), job.sent(), job.failed(),
                job.emailFailed(), job.progress(), job.state(), job.detail());
    }

    @GetMapping("/mensajes/destinatarios")
    @ResponseBody
    public List<RecipientOption> buscarDestinatarios(@RequestParam(defaultValue = "") String q) {
        String term = q == null ? "" : q.trim();
        if (term.length() < 2) return List.of();
        if (term.length() > 80) term = term.substring(0, 80);
        Pattern literalTerm = Pattern.compile(Pattern.quote(term), Pattern.CASE_INSENSITIVE);
        Criteria recipientCriteria = new Criteria().andOperator(
                Criteria.where("activo").is(true),
                new Criteria().orOperator(
                        Criteria.where("nombre").regex(literalTerm),
                        Criteria.where("correo").regex(literalTerm)));
        Query query = Query.query(recipientCriteria)
                .with(Sort.by(Sort.Direction.ASC, "nombre"))
                .limit(8);
        query.fields().include("_id").include("nombre").include("correo");
        return mongoTemplate.find(query, Usuario.class).stream()
                .map(user -> new RecipientOption(user.getId(), user.getNombre(), user.getCorreo()))
                .toList();
    }

    @PostMapping("/mensajes/enviar")
    public String enviarMensaje(
            @RequestParam String recipientId,
            @RequestParam String asunto,
            @RequestParam String mensaje,
            @RequestParam(defaultValue = "GENERAL") String categoria,
            @RequestParam(name = "imagen", required = false) MultipartFile image,
            Authentication authentication,
            HttpServletRequest request,
            RedirectAttributes redirectAttributes) {
        Usuario destinatario = usuarios.findByIdAndActivoTrue(recipientId).orElse(null);
        if (destinatario == null || !destinatario.isActivo()) {
            redirectAttributes.addFlashAttribute("error", "No se encontr\u00f3 una cuenta activa para enviar el mensaje.");
            return "redirect:/admin/global/mensajes";
        }
        String normalizedSubject = asunto == null ? "" : asunto.trim();
        String normalizedMessage = mensaje == null ? "" : mensaje.trim();
        String normalizedCategory = switch (categoria == null ? "GENERAL" : categoria.trim().toUpperCase(java.util.Locale.ROOT)) {
            case "IMPORTANTE" -> "IMPORTANTE";
            case "ACCION_REQUERIDA" -> "ACCION_REQUERIDA";
            default -> "GENERAL";
        };
        if (normalizedSubject.isBlank() || normalizedSubject.length() > 120
                || normalizedMessage.isBlank() || normalizedMessage.length() > 3000) {
            redirectAttributes.addFlashAttribute("error", "Escribe un asunto y un mensaje de hasta 3000 caracteres.");
            return "redirect:/admin/global/mensajes";
        }

        String imageData = null;
        String imageContentType = null;
        if (image != null && !image.isEmpty()) {
            if (image.getSize() > MAX_MESSAGE_IMAGE_BYTES) {
                redirectAttributes.addFlashAttribute("error", "La imagen no puede pesar mÃ¡s de 2 MB.");
                return "redirect:/admin/global/mensajes";
            }
            try {
                byte[] bytes = image.getBytes();
                imageContentType = validatedImageType(bytes);
                if (imageContentType == null) {
                    redirectAttributes.addFlashAttribute("error", "Adjunta una imagen PNG o JPG vÃ¡lida de hasta 2 MB.");
                    return "redirect:/admin/global/mensajes";
                }
                imageData = "data:" + imageContentType + ";base64," + Base64.getEncoder().encodeToString(bytes);
            } catch (IOException exception) {
                redirectAttributes.addFlashAttribute("error", "No se pudo leer la imagen adjunta.");
                return "redirect:/admin/global/mensajes";
            }
        }

        String token = jwtCookieService.getJwtToken(request);
        if (!StringUtils.hasText(token)) {
            redirectAttributes.addFlashAttribute("error", "Tu sesi\u00f3n expir\u00f3. Inicia sesi\u00f3n nuevamente.");
            return "redirect:/admin/global/mensajes";
        }

        try {
            communicationsClient.send(token, destinatario.getId(), destinatario.getNombre(),
                    normalizedSubject, normalizedMessage, imageData, imageContentType, normalizedCategory);
            int emailFailures = emailService.enviarNotificacionMensajeAdministracion(
                    List.of(destinatario.getCorreo()), normalizedSubject, normalizedMessage);

            AdminAuditEvent event = new AdminAuditEvent();
            event.setAdministratorId(currentAdministratorId(authentication));
            event.setAdministratorEmail(authentication.getName());
            event.setAction("ENVIAR_MENSAJE_USUARIO");
            event.setCorrelationId(MDC.get("correlationId"));
            event.setTargetId(destinatario.getId());
            event.setDetails("Mensaje enviado a " + destinatario.getCorreo() + "; asunto="
                    + normalizedSubject + "; categoria=" + normalizedCategory);
            event.setCreatedAt(LocalDateTime.now());
            auditEvents.save(event);

            redirectAttributes.addFlashAttribute("mensaje", emailFailures == 0
                    ? "Mensaje enviado a la bandeja de " + destinatario.getNombre() + " y aviso enviado a su correo."
                    : "El mensaje quedó en la bandeja de " + destinatario.getNombre()
                            + ", pero no se pudo enviar el aviso por correo.");
        } catch (RestClientException exception) {
            redirectAttributes.addFlashAttribute("error", "No se pudo enviar el mensaje. Verifica que Comunicaciones esté activo e inténtalo de nuevo.");
        }
        return "redirect:/admin/global/mensajes";
    }

    public record RecipientOption(String id, String name, String email) { }

    public record BroadcastJobView(String id, long total, long processed, long sent, long failed, long emailFailed,
            int progress, String state, String detail) { }

    private static String validatedImageType(byte[] bytes) throws IOException {
        if (bytes.length < 8) return null;
        String expectedType;
        if (bytes[0] == (byte) 0x89 && bytes[1] == 0x50 && bytes[2] == 0x4e && bytes[3] == 0x47
                && bytes[4] == 0x0d && bytes[5] == 0x0a && bytes[6] == 0x1a && bytes[7] == 0x0a) {
            expectedType = "image/png";
        } else if (bytes.length >= 3 && bytes[0] == (byte) 0xff
                && bytes[1] == (byte) 0xd8 && bytes[2] == (byte) 0xff) {
            expectedType = "image/jpeg";
        } else {
            return null;
        }

        try (ImageInputStream input = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            if (input == null) return null;
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) return null;
            ImageReader reader = readers.next();
            try {
                reader.setInput(input, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (width < 1 || height < 1 || width > 5000 || height > 5000
                        || (long) width * height > 12_000_000L) return null;
            } finally {
                reader.dispose();
            }
        }
        return expectedType;
    }

    private String currentAdministratorId(Authentication authentication) {
        return usuarios.findByCorreoIgnoreCase(authentication.getName())
                .map(Usuario::getId)
                .orElse("");
    }

    public record UserRow(String id, String nombre, String correo, String role, boolean activo,
                          boolean verificado, String telefono, String servicioAsignado,
                          String servicioAsignadoNombre) {
        private static UserRow from(Usuario usuario) {
            return new UserRow(usuario.getId(), usuario.getNombre(), usuario.getCorreo(),
                    usuario.getRole(), usuario.isActivo(), usuario.isVerificado(), usuario.getTelefono(),
                    usuario.getServicioAsignado(), serviceName(usuario.getServicioAsignado()));
        }

        private static String serviceName(String service) {
            if (service == null) return null;
            return switch (service) {
                case "TRANSCARIBE" -> "Transcaribe";
                case "TRANSMILENIO" -> "TransMilenio";
                case "TRANSMETRO" -> "Transmetro";
                case "RECARGAS_MOVIL" -> "Paquetes y recargas";
                case "BILLETERA" -> "Billetera universal";
                case "STREAMING" -> "Servicios de streaming";
                default -> service;
            };
        }
    }

    public record ModeratorService(String code, String name) {}

    public record MessageHistoryRow(String id, String recipientName, String recipientId, String subject,
            String body, boolean hasImage, String category, LocalDateTime readAt, LocalDateTime createdAt) {
        public String categoryLabel() {
            return switch (category == null ? "GENERAL" : category) {
                case "IMPORTANTE" -> "Importante";
                case "ACCION_REQUERIDA" -> "Requiere acción";
                default -> "General";
            };
        }
    }
}
