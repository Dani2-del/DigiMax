package com.Transferencia.Transferencia.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
public class PreviewSecurityConfig {

    @Bean
    SecurityFilterChain previewSecurity(HttpSecurity http) throws Exception {
        http.authorizeHttpRequests(auth -> auth
                .requestMatchers("/", "/css/**", "/actuator/health").permitAll()
                .anyRequest().denyAll());
        return http.build();
    }
}
