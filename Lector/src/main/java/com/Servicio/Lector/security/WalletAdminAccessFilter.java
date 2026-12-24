package com.Servicio.Lector.security;

import java.io.IOException;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import com.digitrans.security.JwtIdentity;
import com.digitrans.security.JwtTokenVerifier;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/** Restricts the reader UI and browser API to Billetera administrators and moderators. */
@Component
public class WalletAdminAccessFilter extends OncePerRequestFilter {
    private final JwtTokenVerifier verifier;
    private final StringRedisTemplate redis;
    private final String accesoPublicUrl;

    public WalletAdminAccessFilter(
            @Value("${app.jwt.public-key:${APP_JWT_PUBLIC_KEY:}}") String publicKey,
            @Value("${app.acceso.base-url:http://localhost:8080}") String accesoPublicUrl,
            StringRedisTemplate redis) {
        this.verifier = new JwtTokenVerifier(publicKey);
        this.accesoPublicUrl = accesoPublicUrl;
        this.redis = redis;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getServletPath();
        return path.startsWith("/internal/") || path.startsWith("/css/") || path.startsWith("/js/")
                || path.startsWith("/images/") || path.startsWith("/error") || path.equals("/favicon.ico");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        String token = accessToken(request);
        if (token == null) {
            rejectUnauthenticated(request, response);
            return;
        }
        final JwtIdentity identity;
        try { identity = verifier.verifyUserSession(token); }
        catch (RuntimeException invalidToken) {
            rejectUnauthenticated(request, response);
            return;
        }
        try {
            if (Boolean.TRUE.equals(redis.hasKey("auth:revoked:" + identity.sessionId()))) {
                rejectUnauthenticated(request, response);
                return;
            }
        } catch (RuntimeException redisFailure) {
            response.sendError(HttpServletResponse.SC_SERVICE_UNAVAILABLE,
                    "No se pudo validar el estado de la sesiÃ³n.");
            return;
        }
        if (!isWalletAdmin(identity)) {
            response.sendError(HttpServletResponse.SC_FORBIDDEN);
            return;
        }
        filterChain.doFilter(request, response);
    }

    private static boolean isWalletAdmin(JwtIdentity identity) {
        return "ROLE_ADMIN".equals(identity.role())
                || ("ROLE_MODERATOR".equals(identity.role())
                        && "BILLETERA".equals(identity.serviceAssignment()));
    }

    private void rejectUnauthenticated(HttpServletRequest request, HttpServletResponse response)
            throws IOException {
        if (request.getServletPath().startsWith("/api/")) response.sendError(HttpServletResponse.SC_UNAUTHORIZED);
        else response.sendRedirect(accesoPublicUrl + "/login");
    }

    private static String accessToken(HttpServletRequest request) {
        String authorization = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (authorization != null && authorization.startsWith("Bearer ")
                && authorization.length() > "Bearer ".length()) return authorization.substring(7);
        Cookie[] cookies = request.getCookies();
        if (cookies != null) for (Cookie cookie : cookies) {
            if ("JWT_TOKEN".equals(cookie.getName()) && !cookie.getValue().isBlank()) return cookie.getValue();
        }
        return null;
    }
}
