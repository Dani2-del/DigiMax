package com.Servicio.Acceso.security;

import java.io.IOException;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;
import org.springframework.stereotype.Component;

import com.Servicio.Acceso.repository.UsuarioRepository;
import com.Servicio.Acceso.service.LoginNotificationService;
import com.Servicio.Acceso.service.UserSessionService;
import com.Servicio.Acceso.service.SecurityActivityService;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

@Component
public class LoginSuccessHandler implements AuthenticationSuccessHandler {

    private final JwtCookieService jwtCookieService;
    private final LoginNotificationService loginNotificationService;
    private final UsuarioRepository usuarios;
    private final UserSessionService userSessions;
    private final SecurityActivityService activity;

    public LoginSuccessHandler(JwtCookieService jwtCookieService,
            LoginNotificationService loginNotificationService,
            UsuarioRepository usuarios,
            UserSessionService userSessions,
            SecurityActivityService activity) {
        this.jwtCookieService = jwtCookieService;
        this.loginNotificationService = loginNotificationService;
        this.usuarios = usuarios;
        this.userSessions = userSessions;
        this.activity = activity;
    }

    @Override
    public void onAuthenticationSuccess(HttpServletRequest request, HttpServletResponse response,
            Authentication authentication) throws IOException, ServletException {
        UserDetails userDetails = (UserDetails) authentication.getPrincipal();
        var usuario = usuarios.findByCorreoIgnoreCase(userDetails.getUsername())
                .orElseThrow(() -> new IllegalStateException("No se encontró la cuenta autenticada."));
        if (usuario.isMfaEnabled()) {
            var pendingSession = request.getSession(true);
            pendingSession.setAttribute("pendingMfaEmail", usuario.getCorreo());
            pendingSession.removeAttribute(
                    org.springframework.security.web.context.HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY);
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
            response.sendRedirect("/mfa/challenge");
            return;
        }
        loginNotificationService.notifyLogin(userDetails.getUsername());
        activity.record(userDetails.getUsername(), "LOGIN", "Inicio de sesión con contraseña.");
        jwtCookieService.addJwtCookie(response, userSessions.createSessionToken(userDetails, request));
        response.sendRedirect("/servicios");
    }
}
