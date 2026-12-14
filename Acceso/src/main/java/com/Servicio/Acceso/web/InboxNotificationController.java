package com.Servicio.Acceso.web;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.client.RestClientException;

import com.Servicio.Acceso.security.JwtCookieService;
import com.Servicio.Acceso.service.CommunicationsClient;

import jakarta.servlet.http.HttpServletRequest;

@Controller
public class InboxNotificationController {

    private final CommunicationsClient communicationsClient;
    private final JwtCookieService jwtCookieService;

    public InboxNotificationController(CommunicationsClient communicationsClient,
            JwtCookieService jwtCookieService) {
        this.communicationsClient = communicationsClient;
        this.jwtCookieService = jwtCookieService;
    }

    @GetMapping("/api/comunicaciones/mensajes/no-leidos")
    @ResponseBody
    public ResponseEntity<CommunicationsClient.UnreadStatus> unreadStatus(HttpServletRequest request) {
        String token = jwtCookieService.getJwtToken(request);
        if (token == null || token.isBlank()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        try {
            CommunicationsClient.UnreadStatus status = communicationsClient.unreadStatus(token);
            if (status == null) {
                return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
            }
            return ResponseEntity.ok(status);
        } catch (RestClientException exception) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
        }
    }
}
