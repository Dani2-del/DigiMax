package com.Streaming.Streaming.config;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneId;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

import com.Streaming.Streaming.service.LimitadorIntentos;

@Configuration
@EnableScheduling
public class StreamingConfig {

    @Bean
    Clock clock(@Value("${app.streaming.zone:America/Bogota}") String zone) {
        return Clock.system(ZoneId.of(zone));
    }

    @Bean
    SecureRandom secureRandom() {
        return new SecureRandom();
    }

    /** Máximo de códigos incorrectos por usuario dentro de la ventana antes de bloquear. */
    @Bean
    LimitadorIntentos limitadorActivacion(
            Clock clock,
            @Value("${app.streaming.activation-max-failures:5}") int maximo,
            @Value("${app.streaming.activation-window-minutes:15}") long minutos) {
        return new LimitadorIntentos(clock, maximo, Duration.ofMinutes(minutos));
    }
}
