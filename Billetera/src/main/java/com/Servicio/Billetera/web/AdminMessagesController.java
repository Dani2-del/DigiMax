package com.Servicio.Billetera.web;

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
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import com.Servicio.Billetera.security.AuthenticatedIdentity;
import com.Servicio.Billetera.security.RemoteAccessAuthenticationFilter;
import com.Servicio.Billetera.service.BilleteraService;
import com.Servicio.Billetera.service.CommunicationsClient;
import com.Servicio.Billetera.service.CommunicationsClient.SendMessageRequest;
import com.Servicio.Billetera.service.WalletUserDirectoryClient;
import com.Servicio.Billetera.service.WalletUserDirectoryClient.UserPage;
import com.Servicio.Billetera.service.WalletUserDirectoryClient.UserSummary;

import jakarta.servlet.http.HttpServletRequest;

@Controller
@RequestMapping("/admin/mensajes")
public class AdminMessagesController {

    static final String SERVICE_CODE = "BILLETERA";
    private static final int RECENT_PAGE_SIZE = 5;
    private static final int HISTORY_PAGE_SIZE = 10;
    private static final int BATCH_SIZE = 100;
    private static final int IDENTITY_CHUNK_SIZE = 200;
    private static final int MAX_GROUP_SIZE = 500;
    private static final int MAX_SEARCH_PAGES = 10;
    private static final long MAX_IMAGE_BYTES = 2L * 1024 * 1024;
    private static final Logger LOGGER = LoggerFactory.getLogger(AdminMessagesController.class);
    private static final ZoneId BOGOTA_ZONE = ZoneId.of("America/Bogota");

    private final CommunicationsClient communicationsClient;
    private final BilleteraService billeteraService;
    private final WalletUserDirectoryClient userDirectory;
    private final String accesoUrl;

    public AdminMessagesController(
            CommunicationsClient communicationsClient,
            BilleteraService billeteraService,
            WalletUserDirectoryClient userDirectory,
            @Value("${app.acceso.base-url}") String accesoUrl) {
        this.communicationsClient = communicationsClient;
        this.billeteraService = billeteraService;
        this.userDirectory = userDirectory;
        this.accesoUrl = accesoUrl;
    }

    @ModelAttribute("serviciosUrl")
    public String serviciosUrl() {
        return accesoUrl + "/servicios";
    }

    @GetMapping
    public String page(
            @AuthenticationPrincipal AuthenticatedIdentity identity,
            @RequestParam(defaultValue = "0") int page,
            HttpServletRequest request,
            Model model) {
        int safePage = Math.max(0, page);
        model.addAttribute("identity", identity);
        long walletAccountsCount = billeteraService.totalCuentasAdministrativas();
        model.addAttribute("activeRecipientsCount", walletAccountsCount);
        loadHistoryIntoModel(accessToken(request), safePage, RECENT_PAGE_SIZE, model);
        return "admin-mensajes-billetera";
    }

    @GetMapping("/historial")
    public String fullHistory(
            @AuthenticationPrincipal AuthenticatedIdentity identity,
            @RequestParam(defaultValue = "0") int page,
            HttpServletRequest request,
            Model model) {
        int safePage = Math.max(0, page);
        model.addAttribute("identity", identity);
        loadHistoryIntoModel(accessToken(request), safePage, HISTORY_PAGE_SIZE, model);

        int currentPage = (int) model.getAttribute("currentPage");
        int totalPages = (int) model.getAttribute("totalPages");
        long startNumber = (long) currentPage * HISTORY_PAGE_SIZE + 1;
        model.addAttribute("startNumber", startNumber);
        model.addAttribute("pageSize", HISTORY_PAGE_SIZE);
        model.addAttribute("pageNumbers", buildPageWindow(currentPage, totalPages));
        return "admin-mensajes-historial-billetera";
    }

    @GetMapping("/destinatarios")
    @ResponseBody
    public ResponseEntity<List<RecipientOption>> searchRecipients(
            @RequestParam(defaultValue = "") String q,
            HttpServletRequest request) {
        String token = accessToken(request);
        if (!StringUtils.hasText(token)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        String term = q == null ? "" : q.trim();
        if (term.length() < 2) {
            return ResponseEntity.ok(List.of());
        }
        if (term.length() > 80) {
            term = term.substring(0, 80);
        }

        Set<String> walletUserIds = Set.copyOf(billeteraService.idsCuentasAdministrativas(null, null));
        if (walletUserIds.isEmpty()) {
            return ResponseEntity.ok(List.of());
        }

        try {
            List<RecipientOption> matches = new ArrayList<>();
            int page = 0;
            while (page < MAX_SEARCH_PAGES && matches.size() < 10) {
                UserPage result = userDirectory.search(term, page, token);
                for (UserSummary user : result.content()) {
                    if (user.active()
                            && walletUserIds.contains(user.id())
                            && isVisibleWalletUser(user)) {
                        matches.add(new RecipientOption(user.id(), displayName(user), user.email()));
                        if (matches.size() == 10) {
                            break;
                        }
                    }
                }
                page++;
                if (page >= result.totalPages()) {
                    break;
                }
            }
            return ResponseEntity.ok(matches);
        } catch (RestClientResponseException exception) {
            LOGGER.warn("Acceso rechaz\u00f3 la b\u00fasqueda de destinatarios de Billetera con HTTP {}.",
                    exception.getStatusCode().value());
            return ResponseEntity.status(exception.getStatusCode()).body(List.of());
        } catch (ResourceAccessException exception) {
            LOGGER.error("No se pudo contactar a Acceso para buscar destinatarios de Billetera.", exception);
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(List.of());
        }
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
            HttpServletRequest request,
            RedirectAttributes redirectAttributes) {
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
                case "INDIVIDUAL" -> handleIndividual(token, recipientId, normalizedSubject,
                        normalizedBody, normalizedCategory, image, redirectAttributes);
                case "GROUP" -> handleGroup(token, recipientIds, normalizedSubject,
                        normalizedBody, normalizedCategory, redirectAttributes);
                case "ALL" -> handleAll(token, normalizedSubject,
                        normalizedBody, normalizedCategory, redirectAttributes);
                default -> {
                    redirectAttributes.addFlashAttribute("error", "Selecciona un tipo de env\u00edo v\u00e1lido.");
                    yield "redirect:/admin/mensajes";
                }
            };
        } catch (RestClientException exception) {
            LOGGER.error("No se pudo completar el env\u00edo de mensajes desde Billetera.", exception);
            redirectAttributes.addFlashAttribute("error",
                    "No se pudo enviar el mensaje. Verifica que Comunicaciones y Acceso est\u00e9n activos e int\u00e9ntalo de nuevo.");
            return "redirect:/admin/mensajes";
        }
    }

    private String handleIndividual(String token, String recipientId, String subject, String body,
            String category, MultipartFile image, RedirectAttributes redirectAttributes) {
        String id = recipientId == null ? "" : recipientId.trim();
        if (id.isEmpty()) {
            redirectAttributes.addFlashAttribute("error", "Selecciona un destinatario de Billetera.");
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

        Set<String> walletUserIds = Set.copyOf(billeteraService.idsCuentasAdministrativas(null, null));
        if (!walletUserIds.contains(id)) {
            redirectAttributes.addFlashAttribute("error",
                    "La cuenta seleccionada no tiene una billetera registrada.");
            return "redirect:/admin/mensajes";
        }
        UserSummary recipient = findActiveWalletUserById(token, id);
        if (recipient == null) {
            redirectAttributes.addFlashAttribute("error",
                    "No se encontr\u00f3 una cuenta activa vinculada a Billetera.");
            return "redirect:/admin/mensajes";
        }
        String recipientName = displayName(recipient);
        communicationsClient.send(token, new SendMessageRequest(
                recipient.id(), recipientName, subject, body, imageData, imageContentType, category, SERVICE_CODE));
        redirectAttributes.addFlashAttribute("mensaje",
                "Mensaje enviado a la bandeja de " + recipientName + " desde Billetera universal.");
        return "redirect:/admin/mensajes";
    }

    private String handleGroup(String token, List<String> recipientIds, String subject, String body,
            String category, RedirectAttributes redirectAttributes) {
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
                    "Para env\u00edo grupal selecciona entre 2 y " + MAX_GROUP_SIZE + " usuarios activos de Billetera.");
            return "redirect:/admin/mensajes";
        }

        Set<String> walletUserIds = Set.copyOf(billeteraService.idsCuentasAdministrativas(null, null));
        List<String> validWalletIds = new ArrayList<>(selectedIds);
        for (String id : validWalletIds) {
            if (!walletUserIds.contains(id)) {
                redirectAttributes.addFlashAttribute("error",
                        "Una o m\u00e1s cuentas seleccionadas no pertenecen a Billetera.");
                return "redirect:/admin/mensajes";
            }
        }

        Map<String, UserSummary> loaded = loadActiveWalletUsersByIds(token, validWalletIds);
        List<UserSummary> recipients = new ArrayList<>(validWalletIds.size());
        for (String id : validWalletIds) {
            UserSummary user = loaded.get(id);
            if (user == null) {
                redirectAttributes.addFlashAttribute("error",
                        "Una o m\u00e1s cuentas seleccionadas no est\u00e1n activas en Billetera.");
                return "redirect:/admin/mensajes";
            }
            recipients.add(user);
        }

        int sent = sendInBatches(token, recipients, subject, body, category);
        redirectAttributes.addFlashAttribute("mensaje",
                "Mensaje enviado a " + sent + " usuarios del grupo seleccionado desde Billetera universal.");
        return "redirect:/admin/mensajes";
    }

    private String handleAll(String token, String subject, String body,
            String category, RedirectAttributes redirectAttributes) {
        List<String> walletIds = billeteraService.idsCuentasAdministrativas(null, null).stream()
                .distinct()
                .toList();
        if (walletIds.isEmpty()) {
            redirectAttributes.addFlashAttribute("error",
                    "No hay usuarios activos vinculados a Billetera para enviar el mensaje.");
            return "redirect:/admin/mensajes";
        }
        Map<String, UserSummary> activeUsers = loadActiveWalletUsersByIds(token, walletIds);
        List<UserSummary> recipients = new ArrayList<>(activeUsers.values());
        if (recipients.isEmpty()) {
            redirectAttributes.addFlashAttribute("error",
                    "No hay usuarios activos vinculados a Billetera para enviar el mensaje.");
            return "redirect:/admin/mensajes";
        }
        int sent = sendInBatches(token, recipients, subject, body, category);
        redirectAttributes.addFlashAttribute("mensaje",
                "Mensaje enviado a " + sent + " usuarios activos de Billetera universal.");
        return "redirect:/admin/mensajes";
    }

    private int sendInBatches(String token, List<UserSummary> recipients, String subject, String body,
            String category) {
        int sent = 0;
        for (int start = 0; start < recipients.size(); start += BATCH_SIZE) {
            int end = Math.min(start + BATCH_SIZE, recipients.size());
            List<SendMessageRequest> batch = new ArrayList<>(end - start);
            for (int i = start; i < end; i++) {
                UserSummary recipient = recipients.get(i);
                batch.add(new SendMessageRequest(
                        recipient.id(), displayName(recipient), subject, body,
                        null, null, category, SERVICE_CODE));
            }
            communicationsClient.sendBatch(token, batch, SERVICE_CODE);
            sent += batch.size();
        }
        return sent;
    }

    private UserSummary findActiveWalletUserById(String token, String id) {
        try {
            UserSummary user = userDirectory.findById(id, token);
            if (user == null || !user.active() || !isVisibleWalletUser(user)) {
                return null;
            }
            return user;
        } catch (RestClientResponseException exception) {
            if (exception.getStatusCode().value() == 404 || exception.getStatusCode().value() == 403) {
                return null;
            }
            throw exception;
        }
    }

    private Map<String, UserSummary> loadActiveWalletUsersByIds(String token, List<String> userIds) {
        Map<String, UserSummary> users = new LinkedHashMap<>();
        for (int start = 0; start < userIds.size(); start += IDENTITY_CHUNK_SIZE) {
            List<String> batch = userIds.subList(start, Math.min(start + IDENTITY_CHUNK_SIZE, userIds.size()));
            for (UserSummary user : userDirectory.findByIds(batch, token)) {
                if (user != null && user.active() && StringUtils.hasText(user.id()) && isVisibleWalletUser(user)) {
                    users.putIfAbsent(user.id(), user);
                }
            }
        }
        return users;
    }

    private static boolean isVisibleWalletUser(UserSummary user) {
        return user != null && ("ROLE_USER".equals(user.role())
                || ("ROLE_MODERATOR".equals(user.role())
                        && SERVICE_CODE.equals(user.serviceAssignment())));
    }

    private void loadHistoryIntoModel(String token, int page, int size, Model model) {
        if (!StringUtils.hasText(token)) {
            addUnavailableHistory(model, page);
            return;
        }
        try {
            CommunicationsClient.HistoryResponse history =
                    communicationsClient.history(token, page, size, SERVICE_CODE);
            if (history == null) {
                addUnavailableHistory(model, page);
                return;
            }
            if (history.totalPages() > 0 && page >= history.totalPages()) {
                history = communicationsClient.history(token, history.totalPages() - 1, size, SERVICE_CODE);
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
            LOGGER.warn("No se pudo consultar el historial de mensajes de Billetera en Comunicaciones.", exception);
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
        Object token = request.getAttribute(RemoteAccessAuthenticationFilter.TOKEN_ATTRIBUTE);
        return token instanceof String value ? value : null;
    }

    private static String normalizeCategory(String category) {
        return switch (category == null ? "GENERAL" : category.trim().toUpperCase(Locale.ROOT)) {
            case "IMPORTANTE" -> "IMPORTANTE";
            case "ACCION_REQUERIDA" -> "ACCION_REQUERIDA";
            default -> "GENERAL";
        };
    }

    private static String displayName(UserSummary user) {
        return StringUtils.hasText(user.name()) ? user.name().trim() : user.email();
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

    public record RecipientOption(String id, String name, String email) { }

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
