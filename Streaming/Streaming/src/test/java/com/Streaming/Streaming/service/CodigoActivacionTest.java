package com.Streaming.Streaming.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.security.SecureRandom;
import java.util.HashSet;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.Streaming.Streaming.model.PlataformaStreaming;

class CodigoActivacionTest {

    private final SecureRandom random = new SecureRandom();

    @Test
    void generaCodigosValidosYUnicosConPrefijoDeLaPlataforma() {
        Set<String> vistos = new HashSet<>();
        for (int i = 0; i < 5000; i++) {
            PlataformaStreaming p = PlataformaStreaming.values()[i % PlataformaStreaming.values().length];
            String codigo = CodigoActivacion.generar(p, random);
            assertThat(codigo).startsWith(p.getPrefijo() + "-").hasSize(24);
            assertThat(CodigoActivacion.formatoValido(CodigoActivacion.normalizar(codigo))).isTrue();
            vistos.add(codigo);
        }
        assertThat(vistos).hasSize(5000);
    }

    @Test
    void normalizaMayusculasEspaciosYSeparadores() {
        String codigo = CodigoActivacion.generar(PlataformaStreaming.NETFLIX, random);
        String esperado = CodigoActivacion.normalizar(codigo);
        assertThat(CodigoActivacion.normalizar(" " + codigo.toLowerCase() + " ")).isEqualTo(esperado);
        assertThat(CodigoActivacion.normalizar(codigo.replace('-', ' '))).isEqualTo(esperado);
        assertThat(CodigoActivacion.normalizar(null)).isEmpty();
    }

    @Test
    void rechazaFormatosInvalidos() {
        assertThat(CodigoActivacion.formatoValido("XXXXAAAAAAAAAAAAAAAA")).isFalse();
        assertThat(CodigoActivacion.formatoValido("NFLXAAAAAAAAAAAAAAA0")).isFalse();
        assertThat(CodigoActivacion.formatoValido("NFLXAAAA")).isFalse();
        assertThat(CodigoActivacion.formatoValido(null)).isFalse();
    }

    @Test
    void hashEsSha256EstableEnHexadecimal() {
        assertThat(CodigoActivacion.hash("A"))
                .isEqualTo("559aead08264d5795d3909718cdd05abd49572e84fe55590eef31a88a08fdffd");
    }
}
