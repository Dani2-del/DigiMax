package com.Streaming.Streaming.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.EnumSet;
import java.util.HashSet;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.Streaming.Streaming.model.PlataformaStreaming;

class CatalogoPorDefectoTest {

    @Test
    void tieneIdsUnicosYPreciosValidos() {
        var planes = CatalogoPorDefecto.planes();
        Set<String> ids = new HashSet<>();
        planes.forEach(p -> {
            ids.add(p.id());
            assertThat(p.precio().signum()).isPositive();
            assertThat(p.nombre().length()).isLessThanOrEqualTo(80);
            assertThat(p.descripcion().length()).isLessThanOrEqualTo(200);
        });
        assertThat(ids).hasSameSizeAs(planes);
    }

    @Test
    void cubreLasSietePlataformas() {
        Set<PlataformaStreaming> cubiertas = EnumSet.noneOf(PlataformaStreaming.class);
        CatalogoPorDefecto.planes().forEach(p -> cubiertas.add(p.plataforma()));
        assertThat(cubiertas).containsExactlyInAnyOrder(PlataformaStreaming.values());
    }

    @Test
    void incluyeLosPlanesAnualesYDeEstudiantes() {
        var planes = CatalogoPorDefecto.planes();
        assertThat(planes).extracting(CatalogoPorDefecto.PlanDefinicion::id).contains(
                "AMAZON_PRIME-ANUAL", "DISNEY_PLUS-ESTANDAR_ANUAL", "DISNEY_PLUS-PREMIUM_ANUAL",
                "PARAMOUNT_PLUS-ESTANDAR_ANUAL", "PARAMOUNT_PLUS-PREMIUM_ANUAL",
                "CRUNCHYROLL-FAN", "CRUNCHYROLL-MEGA_FAN",
                "YOUTUBE_PREMIUM-ESTUDIANTES", "SPOTIFY-ESTUDIANTES");
        planes.stream().filter(p -> p.id().endsWith("ANUAL") || p.id().endsWith("-ANUAL"))
                .forEach(p -> assertThat(p.duracionDias()).isEqualTo(365));
        planes.stream().filter(p -> p.id().endsWith("ESTUDIANTES"))
                .forEach(p -> assertThat(p.requiereVerificacion()).isTrue());
        planes.stream().filter(p -> !p.id().endsWith("ESTUDIANTES"))
                .forEach(p -> assertThat(p.requiereVerificacion()).isFalse());
        planes.forEach(p -> assertThat(p.caracteristicas()).isNotEmpty());
    }
}
