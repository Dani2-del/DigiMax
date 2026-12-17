package com.Streaming.Streaming.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;

class LimitadorIntentosTest {

    private static final class RelojMutable extends Clock {
        Instant ahora = Instant.parse("2026-12-16T10:00:00Z");

        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return ahora; }
    }

    @Test
    void bloqueaTrasElMaximoDeFallosYSeLiberaConElTiempo() {
        RelojMutable reloj = new RelojMutable();
        LimitadorIntentos limitador = new LimitadorIntentos(reloj, 5, Duration.ofMinutes(15));
        for (int i = 0; i < 4; i++) {
            limitador.registrarFallo("u1");
        }
        assertThat(limitador.bloqueado("u1")).isFalse();
        limitador.registrarFallo("u1");
        assertThat(limitador.bloqueado("u1")).isTrue();
        assertThat(limitador.bloqueado("u2")).isFalse();
        reloj.ahora = reloj.ahora.plus(Duration.ofMinutes(16));
        assertThat(limitador.bloqueado("u1")).isFalse();
    }

    @Test
    void reiniciarLimpiaLosFallos() {
        LimitadorIntentos limitador = new LimitadorIntentos(new RelojMutable(), 3, Duration.ofMinutes(15));
        for (int i = 0; i < 3; i++) {
            limitador.registrarFallo("u");
        }
        limitador.reiniciar("u");
        assertThat(limitador.bloqueado("u")).isFalse();
    }
}
