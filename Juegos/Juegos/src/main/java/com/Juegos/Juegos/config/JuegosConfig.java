package com.Juegos.Juegos.config;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.ZoneId;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration
@EnableScheduling
public class JuegosConfig {
    @Bean
    Clock clock(@Value("${app.juegos.zone:America/Bogota}") String zone) { return Clock.system(ZoneId.of(zone)); }
    @Bean
    SecureRandom secureRandom() { return new SecureRandom(); }
}
