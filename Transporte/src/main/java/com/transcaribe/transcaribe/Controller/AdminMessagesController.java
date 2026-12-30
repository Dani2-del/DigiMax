package com.transcaribe.transcaribe.Controller;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.client.RestClientException;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import com.transcaribe.transcaribe.Model.SistemaTransporte;
import com.transcaribe.transcaribe.Model.Usuario;
import com.transcaribe.transcaribe.Repository.UsuarioRepository;
import com.transcaribe.transcaribe.service.AccessIdentityClient;
import com.transcaribe.transcaribe.service.AccessUser;
import com.transcaribe.transcaribe.service.CommunicationsClient;
import com.transcaribe.transcaribe.service.CommunicationsClient.SendMessageRequest;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;

@Controller
@RequestMapping("/admin/mensajes")
public class AdminMessagesController {

    private static final int RECENT_PAGE_SIZE = 5;
    private static final int HISTORY_PAGE_SIZE = 10;
    private static final int BATCH_SIZE = 100;
    private static final int MAX_GROUP_SIZE = 500;
    private static final long MAX_IMAGE_BYTES = 2L * 1024 * 1024;
    private static final Logger LOGGER = LoggerFactory.getLogger(AdminMessagesController.class);
    private static final ZoneId BOGOTA_ZONE = ZoneId.of("America/Bogota");

    private final CommunicationsClient communicationsClient;
    private final UsuarioRepository usuarioRepository;
    private final String accesoUrl;

    public AdminMessagesController(
            CommunicationsClient communicationsClient,
            UsuarioRepository usuarioRepository,
            @Value("${app.acceso.base-url:http://localhost:8080}") String accesoUrl) {
        this.communicationsClient = communicationsClient;
        this.usuarioRepository = usuarioRepository;
        this.accesoUrl = accesoUrl;
    }

    @ModelAttribute("serviciosUrl")
    public String serviciosUrl() {
        return accesoUrl + "/servicios";
    }

    @GetMapping
    public String page(
            @RequestParam(defaultValue = "0") int page,
            Authentication authentication,
            HttpServletRequest request,
            HttpSession session,
            Model model) {
        SistemaTransporte sistema = resolveSistema(authentication, request, session);
        if (sistema == null) {
            return isGlobalAdmin(authentication) ? "redirect:/admin/seleccionar-entidad" : "redirect:/error/403";
        }
        int safePage = Math.max(0, page);
        long activeCount = loadEligibleSystemUsers(sistema).size();
        addCommonModelAttributes(model, authentication, sistema);
        model.addAttribute("activeRecipientsCount", activeCount);
        loadHistoryIntoModel(accessToken(request), sistema, safePage, RECENT_PAGE_SIZE, model);
        return "admin/mensajes";
    }

    @GetMapping("/historial")
    public String fullHistory(
            @RequestParam(defaultValue = "0") int page,
            Authentication authentication,
            HttpServletRequest request,
            HttpSession session,
            Model model) {
        SistemaTransporte sistema = resolveSistema(authentication, request, session);
        if (sistema == null) {
            return isGlobalAdmin(authentication) ? "redirect:/admin/seleccionar-entidad" : "redirect:/error/403";
        }
        int safePage = Math.max(0, page);
        addCommonModelAttributes(model, authentication, sistema);
        loadHistoryIntoModel(accessToken(request), sistema, safePage, HISTORY_PAGE_SIZE, model);

        int currentPage = (int) model.getAttribute("currentPage");
        int totalPages = (int) model.getAttribute("totalPages");
        long startNumber = (long) currentPage * HISTORY_PAGE_SIZE + 1;
        model.addAttribute("startNumber", startNumber);
        model.addAttribute("pageSize", HISTORY_PAGE_SIZE);
        model.addAttribute("pageNumbers", buildPageWindow(currentPage, totalPages));
        return "admin/mensajes-historial";
    }

    @GetMapping("/destinatarios")
    @ResponseBody
    public ResponseEntity<List<RecipientOption>> searchRecipients(
            @RequestParam(defaultValue = "") String q,
            Authentication authentication,
            HttpServletRequest request,
            HttpSession session) {
        SistemaTransporte sistema = resolveSistema(authentication, request, session);
        if (sistema == null) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        String term = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);
        if (term.length() < 2) {
            return ResponseEntity.ok(List.of());
        }
        if (term.length() > 80) {
            term = term.substring(0, 80);
        }
        final String searchTerm = term;
        List<RecipientOption> matches = loadEligibleSystemUsers(sistema).stream()
                .filter(user -> matchesSearch(user, searchTerm))
                .sorted((a, b) -> displayName(a).compareToIgnoreCase(displayName(b)))
                .limit(10)
                .map(user -> new RecipientOption(user.getId(), displayName(user), user.getCorreo(), roleLabel(user.getRole())))
                .toList();
        return ResponseEntity.ok(matches);
    }

    @PostMapping("/enviar")
    public String send(
            @RequestParam(defaultValue = "INDIVIDUAL") String recipientMode,
            @RequestParam(required = false) String recipientId,
            @RequestParam(name = "recipientIds", required = false) List<String> recipientIds,
            @RequestParam String asunto,
            @RequestParam String mensaje,
            @RequestParam(defaultValue = "GENERAL") String categoria,
            @RequestParam(name = "imagen", required = false) MultipartFile image,
            Authentication authentication,
            HttpServletRequest request,
            HttpSession session,
            RedirectAttributes redirectAttributes) {
        SistemaTransporte sistema = resolveSistema(authentication, request, session);
        if (sistema == null) {
            return isGlobalAdmin(authentication) ? "redirect:/admin/seleccionar-entidad" : "redirect:/error/403";
        }
        String token = accessToken(request);
        if (!StringUtils.hasText(token)) {
            redirectAttributes.addFlashAttribute("error", "Tu sesi\u00f3n expir\u00f3. Inicia sesi\u00f3n nuevamente.");
            return "redirect:/admin/mensajes";
        }

        String normalizedSubject = asunto == null ? "" : asunto.trim();
        String normalizedBody = mensaje == null ? "" : mensaje.trim();
        if (normalizedSubject.isBlank() || normalizedSubject.length() > 120
                || normalizedBody.isBlank() || normalizedBody.length() > 3000) {
            redirectAttributes.addFlashAttribute("error",
                    "Escribe un asunto (m\u00e1ximo 120 caracteres) y un mensaje (m\u00e1ximo 3000 caracteres).");
            return "redirect:/admin/mensajes";
        }
        String normalizedCategory = normalizeCategory(categoria);
        String normalizedMode = recipientMode == null ? "INDIVIDUAL" : recipientMode.trim().toUpperCase(Locale.ROOT);

        try {
            return switch (normalizedMode) {
                case "INDIVIDUAL" -> handleIndividual(token, sistema, recipientId, normalizedSubject,
                        normalizedBody, normalizedCategory, image, redirectAttributes);
                case "GROUP" -> handleGroup(token, sistema, recipientIds, normalizedSubject,
                        normalizedBody, normalizedCategory, redirectAttributes);
                case "ALL" -> handleAll(token, sistema, normalizedSubject,
                        normalizedBody, normalizedCategory, redirectAttributes);
                default -> {
                    redirectAttributes.addFlashAttribute("error", "Selecciona un tipo de env\u00edo v\u00e1lido.");
                    yield "redirect:/admin/mensajes";
                }
            };
        } catch (RestClientException exception) {
            LOGGER.error("No se pudo completar el env\u00edo de mensajes desde {}.", sistema.getNombre(), exception);
            redirectAttributes.addFlashAttribute("error",
                    "No se pudo enviar el mensaje. Verifica que Comunicaciones est\u00e9 activo e int\u00e9ntalo de nuevo.");
            return "redirect:/admin/mensajes";
        }
    }

    private String handleIndividual(String token, SistemaTransporte sistema, String recipientId,
            String subject, String body, String category, MultipartFile image,
            RedirectAttributes redirectAttributes) {
        String id = recipientId == null ? "" : recipientId.trim();
        if (id.isEmpty()) {
            redirectAttributes.addFlashAttribute("error", "Selecciona un destinatario de " + sistema.getNombre() + ".");
            return "redirect:/admin/mensajes";
        }
        String imageData = null;
        String imageContentType = null;
        if (image != null && !image.isEmpty()) {
            if (image.getSize() > MAX_IMAGE_BYTES) {
                redirectAttributes.addFlashAttribute("error", "La imagen no puede pesar m\u00e1s de 2 MB.");
                return "redirect:/admin/mensajes";
            }
            try {
                byte[] bytes = image.getBytes();
                imageContentType = validatedImageType(bytes);
                if (imageContentType == null) {
                    redirectAttributes.addFlashAttribute("error",
                            "Adjunta una imagen PNG o JPG v\u00e1lida de hasta 2 MB.");
                    return "redirect:/admin/mensajes";
                }
                imageData = "data:" + imageContentType + ";base64," + Base64.getEncoder().encodeToString(bytes);
            } catch (IOException exception) {
                redirectAttributes.addFlashAttribute("error", "No se pudo leer la imagen adjunta.");
                return "redirect:/admin/mensajes";
            }
        }

        Usuario recipient = findEligibleById(sistema, id);
        if (recipient == null) {
            redirectAttributes.addFlashAttribute("error",
                    "La cuenta seleccionada no est\u00e1 activa o no pertenece a " + sistema.getNombre() + ".");
            return "redirect:/admin/mensajes";
        }
        String recipientName = displayName(recipient);
        communicationsClient.send(token, new SendMessageRequest(
                recipient.getId(), recipientName, subject, body, imageData, imageContentType,
                category, sistema.name()));
        redirectAttributes.addFlashAttribute("mensaje",
                "Mensaje enviado a la bandeja de " + recipientName + " desde " + sistema.getNombre() + ".");
        return "redirect:/admin/mensajes";
    }

    private String handleGroup(String token, SistemaTransporte sistema, List<String> recipientIds,
            String subject, String body, String category, RedirectAttributes redirectAttributes) {
        Set<String> selectedIds = new LinkedHashSet<>();
        if (recipientIds != null) {
            for (String raw : recipientIds) {
                if (StringUtils.hasText(raw)) {
                    selectedIds.add(raw.trim());
                }
            }
        }
        if (selectedIds.size() < 2 || selectedIds.size() > MAX_GROUP_SIZE) {
            redirectAttributes.addFlashAttribute("error",
                    "Para env\u00edo grupal selecciona entre 2 y " + MAX_GROUP_SIZE
                            + " usuarios activos de " + sistema.getNombre() + ".");
            return "redirect:/admin/mensajes";
        }

        Map<String, Usuario> eligibleById = indexById(loadEligibleSystemUsers(sistema));
        List<Usuario> recipients = new ArrayList<>(selectedIds.size());
        for (String id : selectedIds) {
            Usuario user = eligibleById.get(id);
            if (user == null) {
                redirectAttributes.addFlashAttribute("error",
                        "Una o m\u00e1s cuentas seleccionadas no est\u00e1n activas o no pertenecen a "
                                + sistema.getNombre() + ".");
                return "redirect:/admin/mensajes";
            }
            recipients.add(user);
        }

        int sent = sendInBatches(token, sistema, recipients, subject, body, category);
        redirectAttributes.addFlashAttribute("mensaje",
                "Mensaje enviado a " + sent + " usuarios del grupo seleccionado desde " + sistema.getNombre() + ".");
        return "redirect:/admin/mensajes";
    }

    private String handleAll(String token, SistemaTransporte sistema, String subject, String body,
            String category, RedirectAttributes redirectAttributes) {
        List<Usuario> recipients = new ArrayList<>(indexById(loadEligibleSystemUsers(sistema)).values());
        if (recipients.isEmpty()) {
            redirectAttributes.addFlashAttribute("error",
                    "No hay usuarios activos vinculados a " + sistema.getNombre() + " para enviar el mensaje.");
            return "redirect:/admin/mensajes";
        }
        int sent = sendInBatches(token, sistema, recipients, subject, body, category);
        redirectAttributes.addFlashAttribute("mensaje",
                "Mensaje enviado a " + sent + " usuarios activos de " + sistema.getNombre() + ".");
        return "redirect:/admin/mensajes";
    }

    private int sendInBatches(String token, SistemaTransporte sistema, List<Usuario> recipients,
            String subject, String body, String category) {
        int sent = 0;
        for (int start = 0; start < recipients.size(); start += BATCH_SIZE) {
            int end = Math.min(start + BATCH_SIZE, recipients.size());
            List<SendMessageRequest> batch = new ArrayList<>(end - start);
            for (int i = start; i < end; i++) {
                Usuario recipient = recipients.get(i);
                batch.add(new SendMessageRequest(
                        recipient.getId(), displayName(recipient), subject, body,
                        null, null, category, sistema.name()));
            }
            communicationsClient.sendBatch(token, batch, sistema.name());
            sent += batch.size();
        }
        return sent;
    }

    private List<Usuario> loadEligibleSystemUsers(SistemaTransporte sistema) {
        try (var stream = usuarioRepository.streamBySistemaTransporte(sistema)) {
            return stream.filter(user -> isEligibleRecipient(user, sistema)).toList();
        }
    }

    private Usuario findEligibleById(SistemaTransporte sistema, String id) {
        return loadEligibleSystemUsers(sistema).stream()
                .filter(user -> id.equals(user.getId()))
                .findFirst()
                .orElse(null);
    }

    private static boolean isEligibleRecipient(Usuario user, SistemaTransporte sistema) {
        if (user == null || !user.isActivo() || !StringUtils.hasText(user.getId())) {
            return false;
        }
        if (Usuario.ROLE_ADMIN.equals(user.getRole())) {
            return false;
        }
        if (Usuario.ROLE_MODERATOR.equals(user.getRole())) {
            return sistema == user.getSistemaAsignado();
        }
        return Usuario.ROLE_USER.equals(user.getRole()) || Usuario.ROLE_CONDUCTOR.equals(user.getRole());
    }

    private static Map<String, Usuario> indexById(List<Usuario> users) {
        Map<String, Usuario> map = new LinkedHashMap<>();
        for (Usuario user : users) {
            map.putIfAbsent(user.getId(), user);
        }
        return map;
    }

    private static boolean matchesSearch(Usuario user, String term) {
        String name = user.getNombre() == null ? "" : user.getNombre().toLowerCase(Locale.ROOT);
        String email = user.getCorreo() == null ? "" : user.getCorreo().toLowerCase(Locale.ROOT);
        return name.contains(term) || email.contains(term);
    }

    private SistemaTransporte resolveSistema(Authentication authentication, HttpServletRequest request,
            HttpSession session) {
        if (isGlobalAdmin(authentication)) {
            Object raw = session.getAttribute(SistemaTransporte.SESSION_ATTRIBUTE);
            return raw instanceof SistemaTransporte sistema && sistema.estaDisponible() ? sistema : null;
        }
        Object rawUser = request.getAttribute(AccessIdentityClient.USER_ATTRIBUTE);
        if (rawUser instanceof AccessUser accessUser && accessUser.isTransportModerator()) {
            try {
                SistemaTransporte assigned = SistemaTransporte.valueOf(accessUser.serviceAssignment());
                return assigned.estaDisponible() ? assigned : null;
            } catch (IllegalArgumentException exception) {
                return null;
            }
        }
        Object raw = session.getAttribute(SistemaTransporte.SESSION_ATTRIBUTE);
        return raw instanceof SistemaTransporte sistema && sistema.estaDisponible() ? sistema : null;
    }

    private static boolean isGlobalAdmin(Authentication authentication) {
        return authentication != null && authentication.getAuthorities().stream()
                .anyMatch(authority -> Usuario.ROLE_ADMIN.equals(authority.getAuthority()));
    }

    private static void addCommonModelAttributes(Model model, Authentication authentication, SistemaTransporte sistema) {
        model.addAttribute("sistemaActual", sistema);
        model.addAttribute("esAdministradorGlobal", isGlobalAdmin(authentication));
    }

    private void loadHistoryIntoModel(String token, SistemaTransporte sistema, int page, int size, Model model) {
        if (!StringUtils.hasText(token)) {
            addUnavailableHistory(model, page);
            return;
        }
        try {
            CommunicationsClient.HistoryResponse history =
                    communicationsClient.history(token, page, size, sistema.name());
            if (history == null) {
                addUnavailableHistory(model, page);
                return;
            }
            if (history.totalPages() > 0 && page >= history.totalPages()) {
                history = communicationsClient.history(token, history.totalPages() - 1, size, sistema.name());
                if (history == null) {
                    addUnavailableHistory(model, page);
                    return;
                }
            }
            List<MessageHistoryRow> rows = history.messages().stream()
                    .map(AdminMessagesController::toRow)
                    .toList();
            model.addAttribute("messages", rows);
            model.addAttribute("totalMessages", history.total());
            model.addAttribute("currentPage", history.page());
            model.addAttribute("totalPages", history.totalPages());
            model.addAttribute("historyUnavailable", false);
        } catch (RestClientException | IllegalStateException exception) {
            LOGGER.warn("No se pudo consultar el historial de mensajes de {} en Comunicaciones.",
                    sistema.getNombre(), exception);
            addUnavailableHistory(model, page);
        }
    }

    private static List<Integer> buildPageWindow(int currentPage, int totalPages) {
        if (totalPages <= 0) {
            return List.of();
        }
        int start = Math.max(0, currentPage - 2);
        int end = Math.min(totalPages - 1, start + 4);
        start = Math.max(0, end - 4);
        return IntStream.rangeClosed(start, end).boxed().toList();
    }

    private static void addUnavailableHistory(Model model, int page) {
        model.addAttribute("messages", List.of());
        model.addAttribute("totalMessages", 0L);
        model.addAttribute("currentPage", page);
        model.addAttribute("totalPages", 0);
        model.addAttribute("historyUnavailable", true);
    }

    private static String accessToken(HttpServletRequest request) {
        Object token = request.getAttribute(AccessIdentityClient.TOKEN_ATTRIBUTE);
        return token instanceof String value ? value : null;
    }

    private static String normalizeCategory(String category) {
        return switch (category == null ? "GENERAL" : category.trim().toUpperCase(Locale.ROOT)) {
            case "IMPORTANTE" -> "IMPORTANTE";
            case "ACCION_REQUERIDA" -> "ACCION_REQUERIDA";
            default -> "GENERAL";
        };
    }

    private static String displayName(Usuario user) {
        return StringUtils.hasText(user.getNombre()) ? user.getNombre().trim() : user.getCorreo();
    }

    private static String roleLabel(String role) {
        if (Usuario.ROLE_CONDUCTOR.equals(role)) return "Conductor";
        if (Usuario.ROLE_MODERATOR.equals(role)) return "Moderador";
        return "Usuario";
    }

    private static MessageHistoryRow toRow(CommunicationsClient.HistoryMessage message) {
        return new MessageHistoryRow(
                message.id(),
                message.recipientName(),
                message.recipientId(),
                message.subject(),
                message.body(),
                message.hasImage(),
                message.category(),
                message.senderName(),
                message.senderRole(),
                message.readAt() == null ? null : LocalDateTime.ofInstant(message.readAt(), BOGOTA_ZONE),
                message.createdAt() == null ? null : LocalDateTime.ofInstant(message.createdAt(), BOGOTA_ZONE));
    }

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
                        || (long) width * height > 12_000_000L) {
                    return null;
                }
            } finally {
                reader.dispose();
            }
        }
        return expectedType;
    }

    public record RecipientOption(String id, String name, String email, String roleLabel) { }

    public record MessageHistoryRow(
            String id,
            String recipientName,
            String recipientId,
            String subject,
            String body,
            boolean hasImage,
            String category,
            String senderName,
            String senderRole,
            LocalDateTime readAt,
            LocalDateTime createdAt) {

        public String categoryLabel() {
            return switch (category == null ? "GENERAL" : category) {
                case "IMPORTANTE" -> "Importante";
                case "ACCION_REQUERIDA" -> "Requiere acci\u00f3n";
                default -> "General";
            };
        }

        public String senderRoleLabel() {
            return "ROLE_ADMIN".equals(senderRole) ? "Administrador" : "Moderador";
        }
    }
}
