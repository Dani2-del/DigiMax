package com.Servicio.Acceso.security;

import java.io.IOException;
import java.util.Locale;

import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

@Component
public class LoginAttemptFilter extends OncePerRequestFilter {

    public static final String ATTEMPT_KEY_ATTRIBUTE = LoginAttemptFilter.class.getName() + ".key";
    private final LoginAttemptService attempts;

    public LoginAttemptFilter(LoginAttemptService attempts) {
        this.attempts = attempts;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !"POST".equalsIgnoreCase(request.getMethod()) || !"/login".equals(request.getServletPath());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        String email = request.getParameter("correo");
        String address = request.getRemoteAddr() == null ? "unknown" : request.getRemoteAddr();
        String key = address + ":" + (email == null ? "" : email.trim().toLowerCase(Locale.ROOT));
        request.setAttribute(ATTEMPT_KEY_ATTRIBUTE, key);
        long now = System.currentTimeMillis();
        if (!attempts.canTrack(key, now) || attempts.isBlocked(key, now)) {
            response.sendRedirect("/login?throttled=true");
            return;
        }
        filterChain.doFilter(request, response);
    }
}
