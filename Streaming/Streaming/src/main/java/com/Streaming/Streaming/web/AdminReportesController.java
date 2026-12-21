package com.Streaming.Streaming.web;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import com.Streaming.Streaming.model.CompraStreaming;
import com.Streaming.Streaming.model.PlanStreaming;
import com.Streaming.Streaming.model.PlataformaStreaming;
import com.Streaming.Streaming.security.AuthenticatedIdentity;
import com.Streaming.Streaming.security.RolesStreaming;
import com.Streaming.Streaming.service.CatalogoService;
import com.Streaming.Streaming.service.StreamingExcelReportService;

/** Reportes Excel de compras, filtrables por estado, plataforma, plan, tipo de cobro y fechas. */
@Controller
public class AdminReportesController {

    private static final Logger LOGGER = LoggerFactory.getLogger(AdminReportesController.class);
    private static final Set<String> ESTADOS = Set.of(
            CompraStreaming.STATUS_PROCESSING, CompraStreaming.STATUS_PAYMENT_PENDING,
            CompraStreaming.STATUS_PAID, CompraStreaming.STATUS_ACTIVATED, CompraStreaming.STATUS_REJECTED);

    private final MongoTemplate mongoTemplate;
    private final StreamingExcelReportService excelReportService;
    private final CatalogoService catalogo;
    private final Clock clock;
    private final String portalUrl;

    public AdminReportesController(
            MongoTemplate mongoTemplate,
            StreamingExcelReportService excelReportService,
            CatalogoService catalogo,
            Clock clock,
            @Value("${app.portal-url}") String portalUrl) {
        this.mongoTemplate = mongoTemplate;
        this.excelReportService = excelReportService;
        this.catalogo = catalogo;
        this.clock = clock;
        this.portalUrl = portalUrl;
    }

    @GetMapping("/admin/reportes")
    public String reportes(
            @AuthenticationPrincipal AuthenticatedIdentity identity,
            Authentication authentication,
            @RequestAttribute("_csrf") CsrfToken csrfToken,
            Model model) {
        csrfToken.getToken();
        model.addAttribute("_csrf", csrfToken);
        model.addAttribute("identity", identity);
        model.addAttribute("rolEtiqueta", RolesStreaming.etiqueta(authentication));
        model.addAttribute("portalUrl", portalUrl);
        model.addAttribute("plataformas", PlataformaStreaming.values());
        model.addAttribute("planes", catalogo.todosLosPlanes());
        model.addAttribute("etiquetasCompra", EstadosVista.ETIQUETAS_COMPRA);
        return "admin-reportes";
    }

    @GetMapping("/admin/reporte/excel")
    public ResponseEntity<StreamingResponseBody> descargar(
            @RequestParam(defaultValue = "") String estado,
            @RequestParam(defaultValue = "") String plataforma,
            @RequestParam(defaultValue = "") String planId,
            @RequestParam(defaultValue = "") String cobro,
            @RequestParam(name = "columnas", required = false) List<String> claves,
            @RequestParam(required = false) LocalDate desde,
            @RequestParam(required = false) LocalDate hasta,
            @RequestParam(required = false) String nombreReporte) {
        List<StreamingExcelReportService.ReportColumn> columnas =
                StreamingExcelReportService.ReportColumn.fromKeys(claves);
        PlataformaStreaming plataformaElegida = plataforma.isBlank() ? null : buscarPlataforma(plataforma);
        List<PlanStreaming> planes = catalogo.todosLosPlanes();
        boolean rangoInvalido = desde != null && hasta != null && desde.isAfter(hasta);
        boolean estadoInvalido = !estado.isBlank() && !ESTADOS.contains(estado);
        boolean cobroInvalido = !cobro.isBlank() && !Set.of("mensual", "anual").contains(cobro);
        boolean planInvalido = !planId.isBlank() && planes.stream().noneMatch(plan -> planId.equals(plan.getId()));
        boolean plataformaInvalida = !plataforma.isBlank() && plataformaElegida == null;
        if (columnas.isEmpty() || rangoInvalido || estadoInvalido || cobroInvalido || planInvalido
                || plataformaInvalida) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Selecciona al menos una columna y revisa los filtros del reporte.");
        }

        Query query = new Query(criterios(estado, plataformaElegida, planId, cobro, desde, hasta))
                .with(Sort.by(Sort.Direction.DESC, "fecha"));
        String filename = nombreArchivo(nombreReporte);
        StreamingResponseBody archivo = output -> {
            try (Stream<CompraStreaming> filas = mongoTemplate.stream(query, CompraStreaming.class)) {
                excelReportService.writeReport(filas.iterator(), columnas, output);
            } catch (IOException | RuntimeException exception) {
                LOGGER.error("No se pudo generar el reporte Excel de Streaming.", exception);
                throw exception;
            }
        };
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(filename, StandardCharsets.UTF_8).build().toString())
                .contentType(MediaType.parseMediaType(
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(archivo);
    }

    private Criteria criterios(String estado, PlataformaStreaming plataforma, String planId, String cobro,
            LocalDate desde, LocalDate hasta) {
        List<Criteria> filtros = new ArrayList<>();
        if (!estado.isBlank()) {
            filtros.add(Criteria.where("estado").is(estado));
        }
        if (plataforma != null) {
            filtros.add(Criteria.where("plataforma").is(plataforma));
        }
        if (!planId.isBlank()) {
            filtros.add(Criteria.where("planId").is(planId));
        }
        if ("anual".equals(cobro)) {
            filtros.add(Criteria.where("duracionDias").gte(365));
        } else if ("mensual".equals(cobro)) {
            filtros.add(Criteria.where("duracionDias").lt(365));
        }
        if (desde != null) {
            filtros.add(Criteria.where("fecha").gte(desde.atStartOfDay()));
        }
        if (hasta != null) {
            filtros.add(Criteria.where("fecha").lt(hasta.plusDays(1).atStartOfDay()));
        }
        if (filtros.isEmpty()) {
            return new Criteria();
        }
        return filtros.size() == 1 ? filtros.get(0) : new Criteria().andOperator(filtros);
    }

    private static PlataformaStreaming buscarPlataforma(String texto) {
        return Arrays.stream(PlataformaStreaming.values())
                .filter(plataforma -> plataforma.name().equals(texto.trim().toUpperCase(Locale.ROOT)))
                .findFirst().orElse(null);
    }

    private String nombreArchivo(String solicitado) {
        String base = "Reporte_Streaming_" + LocalDate.now(clock);
        String filename = solicitado == null || solicitado.isBlank()
                ? base
                : solicitado.trim()
                        .replaceAll("[\\p{Cntrl}<>:\"/\\\\|?*]", "_")
                        .replaceAll("[. ]+$", "");
        if (filename.length() > 100) {
            filename = filename.substring(0, 100).replaceAll("[. ]+$", "");
        }
        if (filename.isBlank()) {
            filename = base;
        }
        return filename.toLowerCase(Locale.ROOT).endsWith(".xlsx") ? filename : filename + ".xlsx";
    }
}
