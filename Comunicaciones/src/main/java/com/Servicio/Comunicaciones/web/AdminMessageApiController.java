package com.Servicio.Comunicaciones.web;

import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.ArrayList;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import com.Servicio.Comunicaciones.model.InboxMessage;
import com.Servicio.Comunicaciones.repository.InboxMessageRepository;
import com.Servicio.Comunicaciones.security.AuthenticatedIdentity;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

@RestController
@RequestMapping("/api/admin/messages")
public class AdminMessageApiController {

    private static final int PAGE_SIZE = 5;
    private static final int MAX_BATCH_SIZE = 100;
    private static final int MAX_IMAGE_BYTES = 2 * 1024 * 1024;

    private final InboxMessageRepository messages;

    public AdminMessageApiController(InboxMessageRepository messages) {
        this.messages = messages;
    }

    @PostMapping
    public void send(@AuthenticationPrincipal AuthenticatedIdentity sender,
            @RequestHeader(HttpHeaders.AUTHORIZATION) String authorization,
            @Valid @RequestBody SendMessageRequest request) {
        ServiceCatalog.ServiceInfo service = requireSenderAndResolveService(sender, authorization, request.serviceCode());
        validateImage(request.imageData(), request.imageContentType());

        InboxMessage message = new InboxMessage();
        message.setRecipientId(request.recipientId().trim());
        message.setRecipientName(request.recipientName().trim());
        message.setSenderId(sender.id());
        message.setSenderName(sender.name() == null || sender.name().isBlank() ? sender.email() : sender.name());
        message.setSenderRole(sender.role());
        message.setServiceCode(service.code());
        message.setService(service.label());
        message.setSubject(request.subject().trim());
        message.setCategory(normalizeCategory(request.category()));
        message.setBody(request.body().trim());
        message.setImageData(request.imageData());
        message.setImageContentType(request.imageContentType());
        message.setCreatedAt(Instant.now());
        messages.save(message);
    }

    @PostMapping("/batch")
    public void sendBatch(@AuthenticationPrincipal AuthenticatedIdentity sender,
            @RequestHeader(HttpHeaders.AUTHORIZATION) String authorization,
            @Valid @RequestBody BatchSendRequest request) {
        ServiceCatalog.ServiceInfo defaultService = requireSenderAndResolveService(sender, authorization, request.serviceCode());
        if (request.messages() == null || request.messages().isEmpty()
                || request.messages().size() > MAX_BATCH_SIZE) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "El lote debe contener entre 1 y " + MAX_BATCH_SIZE + " mensajes.");
        }

        Instant createdAt = Instant.now();
        List<InboxMessage> batch = new ArrayList<>(request.messages().size());
        for (SendMessageRequest item : request.messages()) {
            validateImage(item.imageData(), item.imageContentType());
            ServiceCatalog.ServiceInfo itemService = "ROLE_ADMIN".equals(sender.role())
                    && item.serviceCode() != null && !item.serviceCode().isBlank()
                    ? resolveAdminService(item.serviceCode())
                    : defaultService;
            InboxMessage message = new InboxMessage();
            message.setRecipientId(item.recipientId().trim());
            message.setRecipientName(item.recipientName().trim());
            message.setSenderId(sender.id());
            message.setSenderName(sender.name() == null || sender.name().isBlank() ? sender.email() : sender.name());
            message.setSenderRole(sender.role());
            message.setServiceCode(itemService.code());
            message.setService(itemService.label());
            message.setSubject(item.subject().trim());
            message.setCategory(normalizeCategory(item.category()));
            message.setBody(item.body().trim());
            message.setImageData(item.imageData());
            message.setImageContentType(item.imageContentType());
            message.setCreatedAt(createdAt);
            batch.add(message);
        }
        messages.saveAll(batch);
    }

    @GetMapping
    public HistoryResponse history(@AuthenticationPrincipal AuthenticatedIdentity requester,
            @RequestHeader(HttpHeaders.AUTHORIZATION) String authorization,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "5") int size,
            @RequestParam(required = false) String service) {
        ServiceCatalog.ServiceInfo resolvedService = requireHistoryAccessAndResolveFilter(requester, authorization, service);
        int safePage = Math.max(page, 0);
        int safeSize = Math.min(Math.max(size, 1), 50);
        PageRequest pageRequest = PageRequest.of(safePage, safeSize, Sort.by(Sort.Direction.DESC, "createdAt"));
        Page<InboxMessage> result = resolvedService == null
                ? messages.findAllByOrderByCreatedAtDesc(pageRequest)
                : messages.findByServiceScope(resolvedService.code(), resolvedService.label(), pageRequest);
        List<HistoryMessage> rows = result.getContent().stream()
                .map(message -> new HistoryMessage(message.getId(), message.getRecipientName(),
                        message.getRecipientId(), message.getSubject(), message.getBody(),
                        message.getImageData() != null && !message.getImageData().isBlank(),
                        message.getImageContentType(), message.getCategory(), message.getReadAt(),
                        message.getCreatedAt(), message.getServiceCode(), message.getService(),
                        message.getSenderName(), message.getSenderRole()))
                .toList();
        return new HistoryResponse(rows, result.getTotalElements(), result.getNumber(),
                result.getTotalPages());
    }

    private static ServiceCatalog.ServiceInfo requireSenderAndResolveService(AuthenticatedIdentity identity,
            String authorization, String requestedServiceCode) {
        if (authorization == null || !authorization.startsWith("Bearer ") || identity == null) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        if ("ROLE_ADMIN".equals(identity.role())) {
            return resolveAdminService(requestedServiceCode);
        }
        if ("ROLE_MODERATOR".equals(identity.role())) {
            return ServiceCatalog.resolveModeratorService(identity.serviceAssignment())
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN,
                            "Tu cuenta de moderador no tiene un servicio v\u00e1lido asignado."));
        }
        throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    }

    private static ServiceCatalog.ServiceInfo requireHistoryAccessAndResolveFilter(AuthenticatedIdentity identity,
            String authorization, String requestedServiceCode) {
        if (authorization == null || !authorization.startsWith("Bearer ") || identity == null) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        if ("ROLE_ADMIN".equals(identity.role())) {
            if (requestedServiceCode == null || requestedServiceCode.isBlank()) {
                return null;
            }
            return resolveAdminService(requestedServiceCode);
        }
        if ("ROLE_MODERATOR".equals(identity.role())) {
            return ServiceCatalog.resolveModeratorService(identity.serviceAssignment())
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN,
                            "Tu cuenta de moderador no tiene un servicio v\u00e1lido asignado."));
        }
        throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    }

    private static ServiceCatalog.ServiceInfo resolveAdminService(String requestedServiceCode) {
        return ServiceCatalog.resolveAdminService(requestedServiceCode)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "El servicio solicitado no es v\u00e1lido."));
    }

    private static String normalizeCategory(String category) {
        return switch (category == null ? "GENERAL" : category.trim().toUpperCase(java.util.Locale.ROOT)) {
            case "IMPORTANTE" -> "IMPORTANTE";
            case "ACCION_REQUERIDA" -> "ACCION_REQUERIDA";
            default -> "GENERAL";
        };
    }

    private static void validateImage(String dataUri, String contentType) {
        if ((dataUri == null || dataUri.isBlank()) && (contentType == null || contentType.isBlank())) return;
        if (dataUri == null || contentType == null
                || !(contentType.equals("image/png") || contentType.equals("image/jpeg"))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Imagen no v\u00e1lida.");
        }
        String prefix = "data:" + contentType + ";base64,";
        if (!dataUri.startsWith(prefix)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Formato de imagen no v\u00e1lido.");
        }
        try {
            byte[] bytes = Base64.getDecoder().decode(dataUri.substring(prefix.length()));
            boolean png = contentType.equals("image/png") && bytes.length >= 8
                    && bytes[0] == (byte) 0x89 && bytes[1] == 0x50 && bytes[2] == 0x4e
                    && bytes[3] == 0x47 && bytes[4] == 0x0d && bytes[5] == 0x0a
                    && bytes[6] == 0x1a && bytes[7] == 0x0a;
            boolean jpeg = contentType.equals("image/jpeg") && bytes.length >= 3
                    && bytes[0] == (byte) 0xff && bytes[1] == (byte) 0xd8 && bytes[2] == (byte) 0xff;
            if (bytes.length > MAX_IMAGE_BYTES || !(png || jpeg)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La imagen debe ser PNG o JPG y pesar hasta 2 MB.");
            }
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Imagen codificada no v\u00e1lida.");
        }
    }

    public record BatchSendRequest(
            @NotNull @Size(min = 1, max = MAX_BATCH_SIZE)
            List<@Valid SendMessageRequest> messages,
            @Size(max = 40) String serviceCode) { }

    public record SendMessageRequest(
            @NotBlank @Size(max = 80) String recipientId,
            @NotBlank @Size(max = 120) String recipientName,
            @NotBlank @Size(max = 120) String subject,
            @NotBlank @Size(max = 3000) String body,
            @Size(max = 2_800_000) String imageData,
            @Size(max = 20) String imageContentType,
            @Size(max = 30) String category,
            @Size(max = 40) String serviceCode) { }

    public record HistoryMessage(String id, String recipientName, String recipientId, String subject,
            String body, boolean hasImage, String imageContentType, String category, Instant readAt,
            Instant createdAt, String serviceCode, String service, String senderName, String senderRole) { }

    public record HistoryResponse(List<HistoryMessage> messages, long total, int page, int totalPages) { }
}
