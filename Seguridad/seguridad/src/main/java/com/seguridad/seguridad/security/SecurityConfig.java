package com.seguridad.seguridad.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.logout.LogoutFilter;

import jakarta.servlet.http.HttpServletResponse;

@Configuration
public class SecurityConfig {

    private static final Logger LOGGER = LoggerFactory.getLogger(SecurityConfig.class);

    @Bean
    RemoteAccessAuthenticationFilter remoteAccessAuthenticationFilter(
            @Value("${app.jwt.public-key:${APP_JWT_PUBLIC_KEY:}}") String jwtPublicKey,
            @Value("${app.cookie.secure:false}") boolean secureCookie, StringRedisTemplate redis) {
        return new RemoteAccessAuthenticationFilter(jwtPublicKey, redis, secureCookie);
    }

    @Bean
    FilterRegistrationBean<RemoteAccessAuthenticationFilter> filterRegistration(
            RemoteAccessAuthenticationFilter filter) {
        FilterRegistrationBean<RemoteAccessAuthenticationFilter> registration =
                new FilterRegistrationBean<>(filter);
        registration.setEnabled(false);
        return registration;
    }

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http,
            @Value("${app.acceso.base-url}") String accessUrl,
            @Value("${app.cookie.secure:false}") boolean secureCookie,
            RemoteAccessAuthenticationFilter authenticationFilter,
            com.seguridad.seguridad.service.AccessSessionsClient sessionsClient) throws Exception {
        http
                .authorizeHttpRequests(authorize -> authorize
                        .requestMatchers("/css/**", "/js/**", "/images/**", "/error", "/error/**",
                                "/recovery", "/recovery/**").permitAll()
                        .anyRequest().authenticated())
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .addFilterBefore(authenticationFilter, LogoutFilter.class)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.IF_REQUIRED))
                .exceptionHandling(exception -> exception.authenticationEntryPoint(
                        (request, response, authException) -> response.sendRedirect(accessUrl + "/login"))
                        .accessDeniedHandler((request, response, accessDeniedException) ->
                                response.sendError(HttpServletResponse.SC_FORBIDDEN)))
                .logout(logout -> logout
                        .logoutUrl("/logout")
                        .addLogoutHandler((request, response, authentication) -> {
                            Object token = request.getAttribute(RemoteAccessAuthenticationFilter.TOKEN_ATTRIBUTE);
                            if (token instanceof String accessToken && !accessToken.isBlank()) {
                                try {
                                    sessionsClient.closeCurrent(accessToken);
                                } catch (RuntimeException exception) {
                                    LOGGER.error("No se pudo revocar la sesión al salir de Seguridad.", exception);
                                }
                            }
                        })
                        .addLogoutHandler((request, response, authentication) -> {
                            ResponseCookie cookie = ResponseCookie.from("JWT_TOKEN", "")
                                    .path("/")
                                    .httpOnly(true)
                                    .secure(secureCookie)
                                    .sameSite("Lax")
                                    .maxAge(0)
                                    .build();
                            response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
                        })
                        .logoutSuccessHandler((request, response, authentication) ->
                                response.sendRedirect(accessUrl + "/login")));
        return http.build();
    }
}
