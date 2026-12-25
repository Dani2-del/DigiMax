package com.transcaribe.transcaribe.Security;

import java.io.IOException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import com.digitrans.security.JwtIdentity;
import com.digitrans.security.JwtTokenVerifier;
import com.transcaribe.transcaribe.Model.SistemaTransporte;
import com.transcaribe.transcaribe.Model.Usuario;
import com.transcaribe.transcaribe.service.AccessIdentityClient;
import com.transcaribe.transcaribe.service.AccessUser;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

@Component
public class RemoteAccessAuthenticationFilter extends OncePerRequestFilter {
    private static final Logger LOGGER = LoggerFactory.getLogger(RemoteAccessAuthenticationFilter.class);
    private final JwtCookieService jwtCookieService;
    private final AccessIdentityClient accessIdentityClient;
    private final JwtTokenVerifier verifier;
    private final StringRedisTemplate redis;

    public RemoteAccessAuthenticationFilter(JwtCookieService jwtCookieService,
            AccessIdentityClient accessIdentityClient, StringRedisTemplate redis,
            @org.springframework.beans.factory.annotation.Value("${app.jwt.public-key:${APP_JWT_PUBLIC_KEY:}}") String publicKey) {
        this.jwtCookieService = jwtCookieService;
        this.accessIdentityClient = accessIdentityClient;
        this.redis = redis;
        this.verifier = new JwtTokenVerifier(publicKey);
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getServletPath();
        return path.equals("/login") || path.equals("/registro") || path.startsWith("/verificar-otp")
                || path.startsWith("/olvido-password") || path.startsWith("/verificar-codigo-recuperar-password")
                || path.startsWith("/validar-codigo-restablecimiento") || path.startsWith("/restablecer-password")
                || path.startsWith("/confirmar-restablecimiento") || path.startsWith("/css/")
                || path.startsWith("/js/") || path.startsWith("/images/") || path.equals("/favicon.ico");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        String token = getToken(request);
        SecurityContextHolder.clearContext();
        if (token != null) {
            final JwtIdentity claims;
            try { claims = verifier.verifyUserSession(token); }
            catch (RuntimeException invalidToken) {
                jwtCookieService.clearCookie(response);
                filterChain.doFilter(request, response);
                return;
            }
            try {
                if (Boolean.TRUE.equals(redis.hasKey("auth:revoked:" + claims.sessionId()))) {
                    jwtCookieService.clearCookie(response);
                } else {
                    AccessUser identity = new AccessUser(claims.id(), claims.name(), claims.email(), claims.role(),
                            claims.active(), claims.verified(), claims.registeredAt(), claims.phone(),
                            claims.serviceAssignment());
                    request.setAttribute(AccessIdentityClient.TOKEN_ATTRIBUTE, token);
                    request.setAttribute(AccessIdentityClient.USER_ATTRIBUTE, identity);
                    String role = Usuario.ROLE_MODERATOR.equals(identity.role())
                            && !identity.isTransportModerator() ? Usuario.ROLE_USER : identity.role();
                    UserDetails principal = User.withUsername(identity.email()).password("").authorities(role).build();
                    SecurityContextHolder.getContext().setAuthentication(
                            new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));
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
        return jwtCookieService.getJwtToken(request);
    }
}
