package com.Servicio.Acceso.security;

import java.io.IOException;

import org.springframework.security.core.Authentication;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;
import org.springframework.stereotype.Component;

import com.Servicio.Acceso.service.SecurityActivityService;
import com.Servicio.Acceso.service.UserSessionService;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

@Component
public class LoginSuccessHandler implements AuthenticationSuccessHandler {

    private final JwtCookieService jwtCookieService;
    private final UserSessionService userSessions;
    private final SecurityActivityService activity;
    private final LoginAttemptService loginAttempts;

    public LoginSuccessHandler(JwtCookieService jwtCookieService,
            UserSessionService userSessions,
            SecurityActivityService activity,
            LoginAttemptService loginAttempts) {
        this.jwtCookieService = jwtCookieService;
        this.userSessions = userSessions;
        this.activity = activity;
        this.loginAttempts = loginAttempts;
    }

    @Override
    public void onAuthenticationSuccess(HttpServletRequest request, HttpServletResponse response,
            Authentication authentication) throws IOException, ServletException {
        AuthenticatedUserPrincipal principal = (AuthenticatedUserPrincipal) authentication.getPrincipal();
        String address = request.getRemoteAddr() == null ? "unknown" : request.getRemoteAddr();
        loginAttempts.recordSuccess(address + ":" + principal.email().trim().toLowerCase(java.util.Locale.ROOT));
        if (principal.mfaEnabled()) {
            var pendingSession = request.getSession(true);
            pendingSession.setAttribute("pendingMfaEmail", principal.email());
            pendingSession.removeAttribute(
                    org.springframework.security.web.context.HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY);
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
            response.sendRedirect("/mfa/challenge");
            return;
        }
        String token = userSessions.createSessionToken(principal, request);
        activity.recordLoginForUserId(principal.id(), "LOGIN", "Inicio de sesion con contrasena.");
        jwtCookieService.addJwtCookie(response, token);
        response.sendRedirect("/servicios");
    }
}
