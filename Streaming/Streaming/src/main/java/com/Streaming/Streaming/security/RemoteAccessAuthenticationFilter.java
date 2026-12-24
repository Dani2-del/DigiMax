package com.Streaming.Streaming.security;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import com.digitrans.security.JwtIdentity;
import com.digitrans.security.JwtTokenVerifier;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

public class RemoteAccessAuthenticationFilter extends OncePerRequestFilter {
    public static final String TOKEN_ATTRIBUTE = RemoteAccessAuthenticationFilter.class.getName() + ".token";
    private static final Logger LOGGER = LoggerFactory.getLogger(RemoteAccessAuthenticationFilter.class);
    private final JwtTokenVerifier verifier;
    private final StringRedisTemplate redis;
    private final boolean secureCookie;

    public RemoteAccessAuthenticationFilter(String publicKey, StringRedisTemplate redis, boolean secureCookie) {
        this.verifier = new JwtTokenVerifier(publicKey);
        this.redis = redis;
        this.secureCookie = secureCookie;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getServletPath();
        return path.startsWith("/css/") || path.startsWith("/js/")
                || path.startsWith("/images/") || path.startsWith("/error");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        String token = getToken(request);
        SecurityContextHolder.clearContext();
        if (token != null) {
            final JwtIdentity identity;
            try { identity = verifier.verifyUserSession(token); }
            catch (RuntimeException invalidToken) {
                expireCookie(response);
                filterChain.doFilter(request, response);
                return;
            }
            try {
                if (Boolean.TRUE.equals(redis.hasKey("auth:revoked:" + identity.sessionId()))) {
                    expireCookie(response);
                } else {
                    AuthenticatedIdentity principal = new AuthenticatedIdentity(
                            identity.id(), identity.email(), identity.name(), identity.role());
                    List<SimpleGrantedAuthority> authorities = new ArrayList<>();
                    authorities.add(new SimpleGrantedAuthority(identity.role()));
                    if ("ROLE_MODERATOR".equals(identity.role())
                            && RolesStreaming.SERVICIO.equals(identity.serviceAssignment())) {
                        authorities.add(new SimpleGrantedAuthority(RolesStreaming.AUTORIDAD_MODERADOR));
                    }
                    request.setAttribute(TOKEN_ATTRIBUTE, token);
                    SecurityContextHolder.getContext().setAuthentication(
                            new UsernamePasswordAuthenticationToken(principal, null, authorities));
                }
            } catch (RuntimeException redisFailure) {
                LOGGER.error("Redis no estÃ¡ disponible para verificar revocaciones de sesiÃ³n.", redisFailure);
                response.sendError(HttpServletResponse.SC_SERVICE_UNAVAILABLE,
                        "No se pudo validar el estado de la sesiÃ³n.");
                return;
            }
        }
        filterChain.doFilter(request, response);
    }

    private String getToken(HttpServletRequest request) {
        String authorization = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (authorization != null && authorization.startsWith("Bearer ")
                && authorization.length() > "Bearer ".length()) return authorization.substring(7);
        if (request.getCookies() != null) {
            for (Cookie cookie : request.getCookies()) if ("JWT_TOKEN".equals(cookie.getName())) return cookie.getValue();
        }
        return null;
    }

    private void expireCookie(HttpServletResponse response) {
        String secure = secureCookie ? "; Secure" : "";
        response.addHeader(HttpHeaders.SET_COOKIE,
                "JWT_TOKEN=; Path=/; Max-Age=0; HttpOnly; SameSite=Lax" + secure);
    }
}
