package com.Servicio.RecargasMovil.security;

import jakarta.servlet.DispatcherType;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.session.SessionManagementFilter;
import org.springframework.security.web.authentication.session.NullAuthenticatedSessionStrategy;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRepository;

@Configuration
public class SecurityConfig {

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
    CsrfTokenRepository csrfTokenRepository(
            @Value("${app.cookie.secure:false}") boolean secureCookie) {
        CookieCsrfTokenRepository repository = new CookieCsrfTokenRepository();
        repository.setCookieName("RECARGAS_XSRF-TOKEN");
        repository.setCookieCustomizer(cookie -> cookie
                .path("/")
                .secure(secureCookie)
                .sameSite("Lax"));
        return repository;
    }

    @Bean
    FilterRegistrationBean<SameOriginUserManagementFilter> sameOriginUserManagementFilterRegistration(
            SameOriginUserManagementFilter filter) {
        FilterRegistrationBean<SameOriginUserManagementFilter> registration =
                new FilterRegistrationBean<>(filter);
        registration.setEnabled(false);
        return registration;
    }

    @Bean
    SameOriginUserManagementFilter sameOriginUserManagementFilter() {
        return new SameOriginUserManagementFilter();
    }

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http,
            @Value("${app.acceso.base-url}") String accesoUrl,
            @Value("${app.cookie.secure:false}") boolean secureCookie,
            RemoteAccessAuthenticationFilter authenticationFilter,
            CsrfTokenRepository csrfTokenRepository,
            SameOriginUserManagementFilter sameOriginUserManagementFilter) throws Exception {
        http
                .csrf(csrf -> csrf
                        .csrfTokenRepository(csrfTokenRepository)
                        .ignoringRequestMatchers("/admin/usuarios/buscar", "/admin/usuarios/*")
                        .ignoringRequestMatchers("/logout"))
                .authorizeHttpRequests(authorize -> authorize
                        .dispatcherTypeMatchers(DispatcherType.ASYNC).permitAll()
                        .requestMatchers("/css/**", "/js/**", "/images/**", "/error", "/error/**").permitAll()
                        .requestMatchers("/admin/**").hasAnyAuthority("MODERATOR_RECARGAS_MOVIL", "ROLE_ADMIN")
                        .anyRequest().authenticated())
                .sessionManagement(session -> session
                        .sessionCreationPolicy(SessionCreationPolicy.STATELESS)
                        .sessionAuthenticationStrategy(new NullAuthenticatedSessionStrategy()))
                .exceptionHandling(exception -> exception.authenticationEntryPoint(
                        (request, response, authException) -> response.sendRedirect(accesoUrl + "/login"))
                        .accessDeniedPage("/error/403"))
                .logout(logout -> logout
                        .logoutUrl("/logout")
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
                                response.sendRedirect(accesoUrl + "/")));
        http.addFilterAfter(authenticationFilter, SessionManagementFilter.class);
        http.addFilterBefore(sameOriginUserManagementFilter, CsrfFilter.class);
        return http.build();
    }
}
