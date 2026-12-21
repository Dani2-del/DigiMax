package com.Streaming.Streaming.web;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.server.ResponseStatusException;

import com.Streaming.Streaming.model.ChatMensajeStreaming;
import com.Streaming.Streaming.security.AuthenticatedIdentity;
import com.Streaming.Streaming.security.RolesStreaming;

/**
 * Chat administrativo: espacio compartido entre los administradores y los moderadores de
 * Streaming. Solo lo pueden usar ellos; Acceso enlaza a esta sala desde sus chats globales.
 */
@Controller
@RequestMapping("/admin/chat")
public class AdminChatController {

    private static final int MAX_MESSAGE_LENGTH = 1000;
    private static final int MAX_MESSAGES = 100;
    private static final DateTimeFormatter DISPLAY_TIME = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");

    private final MongoTemplate mongoTemplate;
    private final Clock clock;
    private final String portalUrl;

    public AdminChatController(
            MongoTemplate mongoTemplate,
            Clock clock,
            @Value("${app.portal-url}") String portalUrl) {
        this.mongoTemplate = mongoTemplate;
        this.clock = clock;
        this.portalUrl = portalUrl;
    }

    @GetMapping
    public String chat(
            @AuthenticationPrincipal AuthenticatedIdentity identity,
            Authentication authentication,
            @RequestAttribute("_csrf") CsrfToken csrfToken,
            Model model) {
        requerirAdministracion(authentication);
        csrfToken.getToken();
        model.addAttribute("_csrf", csrfToken);
        model.addAttribute("identity", identity);
        model.addAttribute("rolEtiqueta", RolesStreaming.etiqueta(authentication));
        model.addAttribute("portalUrl", portalUrl);
        return "admin-chat";
    }

    @GetMapping("/mensajes")
    @ResponseBody
    public List<MessageResponse> messages(Authentication authentication) {
        requerirAdministracion(authentication);
        Query query = new Query().with(Sort.by(Sort.Direction.DESC, "createdAt")).limit(MAX_MESSAGES);
        List<ChatMensajeStreaming> latest = new ArrayList<>(mongoTemplate.find(query, ChatMensajeStreaming.class));
        Collections.reverse(latest);
        return latest.stream().map(AdminChatController::toResponse).toList();
    }

    @PostMapping("/mensajes")
    @ResponseBody
    public MessageResponse sendMessage(
            @RequestParam(name = "texto", required = false) String text,
            @AuthenticationPrincipal AuthenticatedIdentity identity,
            Authentication authentication) {
        requerirAdministracion(authentication);
        String content = text == null ? "" : text.trim();
        if (content.isEmpty() || content.length() > MAX_MESSAGE_LENGTH) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "El mensaje debe tener entre 1 y 1000 caracteres.");
        }
        ChatMensajeStreaming message = new ChatMensajeStreaming();
        message.setAuthorId(identity.id());
        message.setAuthorName(identity.name() == null || identity.name().isBlank()
                ? identity.email() : identity.name());
        message.setAuthorRole(RolesStreaming.etiqueta(authentication));
        message.setText(content);
        message.setCreatedAt(LocalDateTime.now(clock));
        mongoTemplate.save(message);
        return toResponse(message);
    }

    private static void requerirAdministracion(Authentication authentication) {
        if (!RolesStreaming.puedeAdministrar(authentication)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
    }

    private static MessageResponse toResponse(ChatMensajeStreaming message) {
        return new MessageResponse(
                message.getId(),
                message.getAuthorId(),
                message.getAuthorName(),
                message.getAuthorRole(),
                message.getText(),
                message.getCreatedAt() == null ? "" : message.getCreatedAt().format(DISPLAY_TIME));
    }

    public record MessageResponse(
            String id, String authorId, String authorName, String authorRole, String text, String createdAt) {
    }
}
