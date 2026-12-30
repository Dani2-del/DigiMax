package com.Servicio.Comunicaciones.web;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.server.ResponseStatusException;

import com.Servicio.Comunicaciones.model.InboxMessage;
import com.Servicio.Comunicaciones.model.InboxPreference;
import com.Servicio.Comunicaciones.repository.InboxMessageRepository;
import com.Servicio.Comunicaciones.repository.InboxPreferenceRepository;
import com.Servicio.Comunicaciones.security.AuthenticatedIdentity;

@Controller
public class InboxController {

    private static final int PAGE_SIZE = 5;
    private static final Set<String> CATEGORIES = Set.of("GENERAL", "IMPORTANTE", "ACCION_REQUERIDA");
    private static final Set<String> STATUSES = Set.of("ALL", "UNREAD", "READ", "ARCHIVED");

    private final String accesoUrl;
    private final InboxMessageRepository messages;
    private final InboxPreferenceRepository preferences;

    public InboxController(@Value("${app.acceso.base-url}") String accesoUrl,
            InboxMessageRepository messages, InboxPreferenceRepository preferences) {
        this.accesoUrl = accesoUrl;
        this.messages = messages;
        this.preferences = preferences;
    }

    @GetMapping("/")
    public String inbox(@AuthenticationPrincipal AuthenticatedIdentity identity,
            @RequestAttribute("_csrf") CsrfToken csrf,
            @RequestParam(defaultValue = "") String q,
            @RequestParam(defaultValue = "ALL") String status,
            @RequestParam(defaultValue = "ALL") String category,
            Model model) {
        if (identity == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        csrf.getToken();
        model.addAttribute("identity", identity);
        String accountName = identity.name() == null || identity.name().isBlank()
                ? identity.email() : identity.name();
        model.addAttribute("accountName", accountName);
        model.addAttribute("csrf", csrf);
        model.addAttribute("accesoUrl", accesoUrl);
        model.addAttribute("alertsEnabled", alertsEnabled(identity.id()));
        String normalizedStatus = safeStatus(status, false);
        String normalizedCategory = safeCategory(category);
        String normalizedQuery = safeQuery(q);
        Page<MessageRow> inboxMessages = messages.searchInbox(identity.id(), false, normalizedQuery,
                normalizedStatus, normalizedCategory,
                PageRequest.of(0, PAGE_SIZE, Sort.by(Sort.Direction.DESC, "createdAt")))
                .map(InboxController::toRow);
        addInboxPage(model, inboxMessages, false, normalizedQuery, normalizedStatus, normalizedCategory);
        return "communications/inbox";
    }

    @GetMapping("/historial")
    public String history(@AuthenticationPrincipal AuthenticatedIdentity identity,
            @RequestAttribute("_csrf") CsrfToken csrf,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "") String q,
            @RequestParam(defaultValue = "ALL") String status,
            @RequestParam(defaultValue = "ALL") String category,
            Model model) {
        if (identity == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        csrf.getToken();
        model.addAttribute("identity", identity);
        String accountName = identity.name() == null || identity.name().isBlank()
                ? identity.email() : identity.name();
        model.addAttribute("accountName", accountName);
        model.addAttribute("csrf", csrf);
        model.addAttribute("accesoUrl", accesoUrl);
        model.addAttribute("alertsEnabled", alertsEnabled(identity.id()));

        String normalizedStatus = safeStatus(status, true);
        String normalizedCategory = safeCategory(category);
        String normalizedQuery = safeQuery(q);
        int requestedPage = Math.max(0, page);
        Page<MessageRow> inboxMessages = messages.searchInbox(identity.id(), true, normalizedQuery,
                normalizedStatus, normalizedCategory,
                PageRequest.of(requestedPage, PAGE_SIZE, Sort.by(Sort.Direction.DESC, "createdAt")))
                .map(InboxController::toRow);
        if (inboxMessages.getTotalPages() > 0 && requestedPage >= inboxMessages.getTotalPages()) {
            inboxMessages = messages.searchInbox(identity.id(), true, normalizedQuery, normalizedStatus, normalizedCategory,
                    PageRequest.of(inboxMessages.getTotalPages() - 1, PAGE_SIZE,
                            Sort.by(Sort.Direction.DESC, "createdAt")))
                    .map(InboxController::toRow);
        }
        addInboxPage(model, inboxMessages, true, normalizedQuery, normalizedStatus, normalizedCategory);
        return "communications/inbox";
    }

    @PostMapping("/api/inbox/{id}/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void markAsRead(@PathVariable String id,
            @AuthenticationPrincipal AuthenticatedIdentity identity) {
        InboxMessage message = ownedMessage(id, identity);
        if (message.getReadAt() == null) {
            message.setReadAt(Instant.now());
            messages.save(message);
        }
    }

    @PostMapping("/api/inbox/{id}/archive")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void archive(@PathVariable String id,
            @AuthenticationPrincipal AuthenticatedIdentity identity) {
        InboxMessage message = ownedMessage(id, identity);
        message.setArchivedAt(Instant.now());
        if (message.getReadAt() == null) message.setReadAt(Instant.now());
        messages.save(message);
    }

    @PostMapping("/api/inbox/{id}/restore")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void restore(@PathVariable String id,
            @AuthenticationPrincipal AuthenticatedIdentity identity) {
        InboxMessage message = ownedMessage(id, identity);
        message.setArchivedAt(null);
        messages.save(message);
    }

    private InboxMessage ownedMessage(String id, AuthenticatedIdentity identity) {
        return messages.findById(id)
                .filter(candidate -> identity != null && identity.id().equals(candidate.getRecipientId()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    @GetMapping("/api/inbox/unread-status")
    @ResponseBody
    public UnreadStatus unreadStatus(@AuthenticationPrincipal AuthenticatedIdentity identity) {
        if (identity == null) return new UnreadStatus(0, null, true);
        long unreadCount = messages.countByRecipientIdAndArchivedAtIsNullAndReadAtIsNull(identity.id());
        String latestMessageId = messages.findTopByRecipientIdAndArchivedAtIsNullOrderByCreatedAtDesc(identity.id())
                .map(InboxMessage::getId).orElse(null);
        boolean alertsEnabled = preferences.findById(identity.id())
                .map(InboxPreference::isNewMessageAlertsEnabled).orElse(true);
        return new UnreadStatus(unreadCount, latestMessageId, alertsEnabled);
    }

    @GetMapping("/api/inbox/preferences")
    @ResponseBody
    public PreferenceResponse getPreferences(@AuthenticationPrincipal AuthenticatedIdentity identity) {
        if (identity == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        boolean enabled = preferences.findById(identity.id())
                .map(InboxPreference::isNewMessageAlertsEnabled).orElse(true);
        return new PreferenceResponse(enabled);
    }

    @PostMapping("/api/inbox/preferences")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void updatePreferences(@AuthenticationPrincipal AuthenticatedIdentity identity,
            @RequestBody PreferenceRequest request) {
        if (identity == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        if (request == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        InboxPreference preference = preferences.findById(identity.id()).orElseGet(InboxPreference::new);
        preference.setRecipientId(identity.id());
        preference.setNewMessageAlertsEnabled(request.newMessageAlertsEnabled());
        preferences.save(preference);
    }

    private static void addInboxPage(Model model, Page<MessageRow> messages,
            boolean historyView, String query, String status, String category) {
        model.addAttribute("messages", messages.getContent());
        model.addAttribute("messageCount", messages.getTotalElements());
        model.addAttribute("historyView", historyView);
        model.addAttribute("currentPage", messages.getNumber());
        model.addAttribute("totalPages", messages.getTotalPages());
        model.addAttribute("searchQuery", query == null ? "" : query);
        model.addAttribute("selectedStatus", status);
        model.addAttribute("selectedCategory", category);
    }

    private static String safeStatus(String status, boolean historyView) {
        String normalized = status == null ? "ALL" : status.trim().toUpperCase(java.util.Locale.ROOT);
        if (!STATUSES.contains(normalized) || (!historyView && "ARCHIVED".equals(normalized))) return "ALL";
        return normalized;
    }

    private static String safeCategory(String category) {
        String normalized = category == null ? "ALL" : category.trim().toUpperCase(java.util.Locale.ROOT);
        return "ALL".equals(normalized) || CATEGORIES.contains(normalized) ? normalized : "ALL";
    }

    private static String safeQuery(String query) {
        if (query == null) return "";
        String normalized = query.trim();
        return normalized.length() > 100 ? normalized.substring(0, 100) : normalized;
    }

    private boolean alertsEnabled(String recipientId) {
        return preferences.findById(recipientId)
                .map(InboxPreference::isNewMessageAlertsEnabled).orElse(true);
    }

    private static MessageRow toRow(InboxMessage message) {
        ZoneId zone = ZoneId.of("America/Bogota");
        Instant sentAt = message.getCreatedAt();
        String service = displayService(message.getService());
        String serviceCode = resolveServiceCode(message.getServiceCode(), service);
        return new MessageRow(message.getId(), message.getSubject(), message.getBody(),
                message.getSenderName(), senderRoleLabel(message.getSenderRole(), service),
                serviceCode, service, message.getImageData(), message.getReadAt() == null,
                message.getArchivedAt() != null,
                message.getCategory() == null ? "GENERAL" : message.getCategory(),
                categoryLabel(message.getCategory()),
                message.getReadAt() == null ? null : LocalDateTime.ofInstant(message.getReadAt(), zone),
                sentAt == null ? null : LocalDateTime.ofInstant(sentAt, zone));
    }

    private static String resolveServiceCode(String serviceCode, String service) {
        if (serviceCode != null && !serviceCode.isBlank()) {
            return serviceCode.trim().toUpperCase(java.util.Locale.ROOT);
        }
        if (service == null || service.isBlank() || service.startsWith("Administraci")) {
            return ServiceCatalog.ADMIN_SERVICE_CODE;
        }
        String normalized = service.trim().toLowerCase(java.util.Locale.ROOT);
        if (normalized.contains("recargas")) return "RECARGAS_MOVIL";
        if (normalized.contains("billetera")) return "BILLETERA";
        if (normalized.contains("transcaribe")) return "TRANSCARIBE";
        if (normalized.contains("transmilenio")) return "TRANSMILENIO";
        if (normalized.contains("transmetro")) return "TRANSMETRO";
        if (normalized.contains("streaming")) return "STREAMING";
        return ServiceCatalog.ADMIN_SERVICE_CODE;
    }

    private static String categoryLabel(String category) {
        return switch (category == null ? "GENERAL" : category) {
            case "IMPORTANTE" -> "Importante";
            case "ACCION_REQUERIDA" -> "Requiere acción";
            default -> "General";
        };
    }

    private static String displayService(String service) {
        if (service != null && service.startsWith("Administraci")) {
            return "Administraci\u00f3n global";
        }
        return service;
    }

    private static String senderRoleLabel(String senderRole, String service) {
        if ("ROLE_ADMIN".equals(senderRole) || (senderRole == null && service != null
                && service.startsWith("Administraci"))) {
            return "Administrador de DigiTrans";
        }
        if ("ROLE_MODERATOR".equals(senderRole)) {
            return service == null || service.startsWith("Administraci")
                    ? "Moderador de DigiTrans" : "Moderador de " + service;
        }
        return service == null ? "Equipo de DigiTrans" : "Equipo de " + service;
    }

    public record MessageRow(String id, String subject, String body, String senderName,
            String senderRoleLabel, String serviceCode,
            String service, String imageData, boolean unread, boolean archived, String category,
            String categoryLabel, LocalDateTime readAt, LocalDateTime sentAt) { }

    public record UnreadStatus(long unreadCount, String latestMessageId, boolean alertsEnabled) { }
    public record PreferenceResponse(boolean newMessageAlertsEnabled) { }
    public record PreferenceRequest(boolean newMessageAlertsEnabled) { }
}
