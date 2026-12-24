package com.Streaming.Streaming.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRepository;

import jakarta.servlet.DispatcherType;

/**
 * Seguridad del módulo: sin sesión propia (STATELESS), identidad validada contra Acceso y CSRF
 * por cookie. La cookie CSRF tiene nombre propio porque las cookies de {@code localhost} se
 * comparten entre puertos y no deben pisarse con las de otros módulos.
 */
@Configuration
public class SecurityConfig {

    static final String CSRF_COOKIE = "STREAMING_XSRF-TOKEN";

    @Bean
    RemoteAccessAuthenticationFilter remoteAccessAuthenticationFilter(
            @Value("${app.jwt.public-key:${APP_JWT_PUBLIC_KEY:}}") String jwtPublicKey,
            @Value("${app.cookie.secure:false}") boolean secureCookie, StringRedisTemplate redis) {
        return new RemoteAccessAuthenticationFilter(jwtPublicKey, redis, secureCookie);
    }

    /** El filtro se registra solo en la cadena de Spring Security, no como filtro de servlet. */
    @Bean
    FilterRegistrationBean<RemoteAccessAuthenticationFilter> remoteAccessFilterRegistration(
            RemoteAccessAuthenticationFilter filter) {
        FilterRegistrationBean<RemoteAccessAuthenticationFilter> registration =
                new FilterRegistrationBean<>(filter);
        registration.setEnabled(false);
        return registration;
    }

    @Bean
    CsrfTokenRepository csrfTokenRepository(@Value("${app.cookie.secure:false}") boolean secureCookie) {
        CookieCsrfTokenRepository repository = new CookieCsrfTokenRepository();
        repository.setCookieName(CSRF_COOKIE);
        repository.setCookieCustomizer(cookie -> cookie
                .path("/")
                .secure(secureCookie)
                .sameSite("Lax"));
        return repository;
    }

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http,
            @Value("${app.acceso.base-url}") String accesoUrl,
            RemoteAccessAuthenticationFilter authenticationFilter,
            CsrfTokenRepository csrfTokenRepository) throws Exception {
        http
                .csrf(csrf -> csrf.csrfTokenRepository(csrfTokenRepository))
                .authorizeHttpRequests(authorize -> authorize
                        .dispatcherTypeMatchers(DispatcherType.ASYNC).permitAll()
                        .requestMatchers("/css/**", "/js/**", "/images/**", "/error", "/error/**",
                                "/actuator/health").permitAll()
                        .requestMatchers("/admin/**").hasAnyAuthority(RolesStreaming.AUTORIDAD_ADMIN,
                                RolesStreaming.AUTORIDAD_MODERADOR)
                        .anyRequest().authenticated())
                .addFilterBefore(authenticationFilter, UsernamePasswordAuthenticationFilter.class)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(exception -> exception
                        .authenticationEntryPoint((request, response, authException) ->
                                response.sendRedirect(accesoUrl + "/login"))
                        .accessDeniedPage("/error/403"));
        return http.build();
    }
}
