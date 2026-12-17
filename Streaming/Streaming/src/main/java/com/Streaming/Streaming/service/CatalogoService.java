package com.Streaming.Streaming.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.Streaming.Streaming.model.PlanStreaming;
import com.Streaming.Streaming.model.PlataformaStreaming;
import com.Streaming.Streaming.repository.PlanStreamingRepository;

@Service
public class CatalogoService {

    static final BigDecimal PRECIO_MAXIMO = new BigDecimal("1000000");

    private static final Logger LOGGER = LoggerFactory.getLogger(CatalogoService.class);
    private static final Comparator<PlanStreaming> POR_PRECIO = Comparator
            .comparingInt(PlanStreaming::getDuracionDias).thenComparing(PlanStreaming::getPrecio);

    private final PlanStreamingRepository planes;
    private final Clock clock;

    public CatalogoService(PlanStreamingRepository planes, Clock clock) {
        this.planes = planes;
        this.clock = clock;
    }

    /** Planes activos agrupados por plataforma, en el orden de {@link PlataformaStreaming} y por precio. */
    public Map<PlataformaStreaming, List<PlanStreaming>> planesActivosPorPlataforma() {
        Map<PlataformaStreaming, List<PlanStreaming>> agrupados = new EnumMap<>(PlataformaStreaming.class);
        List<PlanStreaming> activos = planes.findByActivoTrue();
        for (PlataformaStreaming plataforma : PlataformaStreaming.values()) {
            List<PlanStreaming> deLaPlataforma = activos.stream()
                    .filter(plan -> plan.getPlataforma() == plataforma)
                    .sorted(POR_PRECIO)
                    .toList();
            if (!deLaPlataforma.isEmpty()) {
                agrupados.put(plataforma, deLaPlataforma);
            }
        }
        return agrupados;
    }

    public List<PlanStreaming> todosLosPlanes() {
        return planes.findAll().stream()
                .sorted(Comparator.comparing(PlanStreaming::getPlataforma).thenComparing(POR_PRECIO))
                .toList();
    }

    /** Cambia el precio y la disponibilidad de un plan desde el panel de administración. */
    public PlanStreaming actualizarPlan(String planId, BigDecimal precio, boolean activo) {
        PlanStreaming plan = planes.findById(planId)
                .orElseThrow(() -> new IllegalArgumentException("No se encontró el plan seleccionado."));
        if (precio == null || precio.compareTo(BigDecimal.ZERO) <= 0 || precio.compareTo(PRECIO_MAXIMO) > 0) {
            throw new IllegalArgumentException("El precio debe ser mayor que cero y no superar $1.000.000 COP.");
        }
        plan.setPrecio(precio.setScale(2, RoundingMode.HALF_UP));
        plan.setActivo(activo);
        plan.setActualizadoEn(LocalDateTime.now(clock));
        return planes.save(plan);
    }

    /**
     * Sincroniza el catálogo con las definiciones por defecto. Crea los planes que faltan y
     * actualiza su texto, beneficios y duración, pero nunca pisa un precio ni una disponibilidad
     * que un administrador ya haya cambiado. Los planes que ya no existen en el catálogo se
     * desactivan (no se borran, para conservar el historial de compras).
     */
    public int sembrarCatalogoInicial() {
        int creados = 0;
        Set<String> vigentes = new HashSet<>();
        for (CatalogoPorDefecto.PlanDefinicion definicion : CatalogoPorDefecto.planes()) {
            vigentes.add(definicion.id());
            PlanStreaming plan = planes.findById(definicion.id()).orElse(null);
            boolean nuevo = plan == null;
            if (nuevo) {
                plan = new PlanStreaming();
                plan.setId(definicion.id());
                plan.setPrecio(definicion.precio());
                plan.setActivo(true);
                creados++;
            }
            plan.setPlataforma(definicion.plataforma());
            plan.setNombre(definicion.nombre());
            plan.setDescripcion(definicion.descripcion());
            plan.setCaracteristicas(definicion.caracteristicas());
            plan.setDuracionDias(definicion.duracionDias());
            plan.setRequiereVerificacion(definicion.requiereVerificacion());
            if (nuevo) {
                plan.setActualizadoEn(LocalDateTime.now(clock));
            }
            planes.save(plan);
        }
        for (PlanStreaming existente : planes.findAll()) {
            if (!vigentes.contains(existente.getId()) && existente.isActivo()) {
                existente.setActivo(false);
                existente.setActualizadoEn(LocalDateTime.now(clock));
                planes.save(existente);
                LOGGER.info("Plan retirado del catálogo de Streaming: {}.", existente.getId());
            }
        }
        if (creados > 0) {
            LOGGER.info("Catálogo de Streaming sembrado: {} planes nuevos.", creados);
        }
        return creados;
    }
}
