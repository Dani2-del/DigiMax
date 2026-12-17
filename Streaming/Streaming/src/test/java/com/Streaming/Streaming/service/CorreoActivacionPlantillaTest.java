package com.Streaming.Streaming.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;

import org.junit.jupiter.api.Test;

class CorreoActivacionPlantillaTest {

    private static final String CODIGO = "NFLX-ABCD-EFGH-JKLM-NPQR";

    @Test
    void incluyeElCodigoYFormateaElPrecio() {
        var correo = CorreoActivacionPlantilla.crear("Ana", "Netflix", "Estándar",
                new BigDecimal("29900.00"), 30, "op-1", CODIGO, "http://localhost:8091/#activar");
        assertThat(correo.asunto()).isEqualTo("Tu código de activación de Netflix · Digitrans");
        assertThat(correo.texto()).contains(CODIGO).contains("COP $29.900");
        assertThat(correo.html()).contains(CODIGO).contains("COP $29.900");
    }

    @Test
    void neutralizaInyeccionDeHtmlYDeCabeceras() {
        var correo = CorreoActivacionPlantilla.crear("Ana <script>", "Netflix", "Estándar\r\nBcc: x@y.z",
                new BigDecimal("29900"), 30, "op-1", CODIGO, "http://localhost:8091/");
        assertThat(correo.asunto()).doesNotContain("\r").doesNotContain("\n");
        assertThat(correo.html()).doesNotContain("<script>").contains("&lt;script&gt;");
    }

    @Test
    void descartaEnlacesQueNoSonHttp() {
        var correo = CorreoActivacionPlantilla.crear(null, "Spotify", "Individual",
                new BigDecimal("18500"), 30, "op-2", CODIGO, "javascript:alert(1)");
        assertThat(correo.html()).doesNotContain("javascript:");
        assertThat(correo.texto()).doesNotContain("javascript:").startsWith("Hola,");
    }

    @Test
    void formateaPesosColombianos() {
        assertThat(CorreoActivacionPlantilla.formatearPesos(new BigDecimal("1000000"))).isEqualTo("COP $1.000.000");
    }
}
