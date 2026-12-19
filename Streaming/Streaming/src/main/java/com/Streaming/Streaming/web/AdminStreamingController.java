package com.Streaming.Streaming.web;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import com.Streaming.Streaming.model.CompraStreaming;
import com.Streaming.Streaming.model.PlanStreaming;
import com.Streaming.Streaming.model.PlataformaStreaming;
import com.Streaming.Streaming.repository.CompraStreamingRepository;
import com.Streaming.Streaming.security.AuthenticatedIdentity;
import com.Streaming.Streaming.security.RolesStreaming;
import com.Streaming.Streaming.service.CatalogoService;
import com.Streaming.Streaming.service.EntregaCodigoService;

/**
 * Panel de administración y moderación, organizado por secciones: resumen, catálogo (se elige una
 * plataforma y se ven sus planes) y compras.
 */
@Controller
public class AdminStreamingController {

    /** Resumen de una plataforma para la pantalla de selección del catálogo. */
    public record ResumenPlataforma(PlataformaStreaming plataforma, long activos, long total, BigDecimal desde) {
    }

    private static final Comparator<PlanStreaming> ORDEN_PLANES = Comparator
            .comparingInt(PlanStreaming::getDuracionDias).thenComparing(PlanStreaming::getPrecio);

    private final CatalogoService catalogo;
    private final CompraStreamingRepository compras;
    private final EntregaCodigoService entrega;
    private final Clock clock;
    private final String portalUrl;

    public AdminStreamingController(
            CatalogoService catalogo,
            CompraStreamingRepository compras,
            EntregaCodigoService entrega,
            Clock clock,
            @Value("${app.portal-url}") String portalUrl) {
        this.catalogo = catalogo;
        this.compras = compras;
        this.entrega = entrega;
        this.clock = clock;
        this.portalUrl = portalUrl;
    }

    // ------------------------------------------------------------------ resumen

    @GetMapping("/admin")
    public String panel(
            @AuthenticationPrincipal AuthenticatedIdentity identity,
            Authentication authentication,
            @RequestAttribute("_csrf") CsrfToken csrfToken,
            Model model) {
        base(model, identity, authentication, csrfToken);
        List<CompraStreaming> ultimas = compras.findTop100ByOrderByFechaDesc();
        List<PlanStreaming> planes = catalogo.todosLosPlanes();
        model.addAttribute("totalCompras", ultimas.size());
        model.addAttribute("enProceso", contar(ultimas,
                CompraStreaming.STATUS_PROCESSING, CompraStreaming.STATUS_PAYMENT_PENDING));
        model.addAttribute("pagadas", contar(ultimas, CompraStreaming.STATUS_PAID));
        model.addAttribute("activadas", contar(ultimas, CompraStreaming.STATUS_ACTIVATED));
        model.addAttribute("rechazadas", contar(ultimas, CompraStreaming.STATUS_REJECTED));
        model.addAttribute("planesActivos", planes.stream().filter(PlanStreaming::isActivo).count());
        model.addAttribute("planesTotal", planes.size());
        model.addAttribute("ingresosAprobados", ultimas.stream()
                .filter(compra -> CompraStreaming.STATUS_PAID.equals(compra.getEstado())
                        || CompraStreaming.STATUS_ACTIVATED.equals(compra.getEstado()))
                .map(CompraStreaming::getMonto)
                .reduce(BigDecimal.ZERO, BigDecimal::add));
        return "admin-streaming";
    }

    // ------------------------------------------------------------------ catálogo

    /** Primer paso: elegir la plataforma de streaming. */
    @GetMapping("/admin/catalogo")
    public String catalogoPlataformas(
            @AuthenticationPrincipal AuthenticatedIdentity identity,
            Authentication authentication,
            @RequestAttribute("_csrf") CsrfToken csrfToken,
            Model model) {
        base(model, identity, authentication, csrfToken);
        List<PlanStreaming> planes = catalogo.todosLosPlanes();
        List<ResumenPlataforma> resumenes = Arrays.stream(PlataformaStreaming.values())
                .map(plataforma -> {
                    List<PlanStreaming> deLaPlataforma = planes.stream()
                            .filter(plan -> plan.getPlataforma() == plataforma).toList();
                    BigDecimal desde = deLaPlataforma.stream()
                            .filter(plan -> !plan.isAnual())
                            .map(PlanStreaming::getPrecio)
                            .min(Comparator.naturalOrder()).orElse(null);
                    return new ResumenPlataforma(plataforma,
                            deLaPlataforma.stream().filter(PlanStreaming::isActivo).count(),
                            deLaPlataforma.size(), desde);
                })
                .toList();
        model.addAttribute("resumenes", resumenes);
        return "admin-catalogo";
    }

    /** Segundo paso: los planes de la plataforma elegida, con precio y activar o desactivar. */
    @GetMapping("/admin/catalogo/{plataforma}")
    public String catalogoPlanes(
            @PathVariable String plataforma,
            @AuthenticationPrincipal AuthenticatedIdentity identity,
            Authentication authentication,
            @RequestAttribute("_csrf") CsrfToken csrfToken,
            RedirectAttributes redirectAttributes,
            Model model) {
        PlataformaStreaming elegida = parsearPlataforma(plataforma);
        if (elegida == null) {
            redirectAttributes.addFlashAttribute("error", "Esa plataforma no existe en el catálogo.");
            return "redirect:/admin/catalogo";
        }
        base(model, identity, authentication, csrfToken);
        model.addAttribute("plataforma", elegida);
        model.addAttribute("planes", catalogo.todosLosPlanes().stream()
                .filter(plan -> plan.getPlataforma() == elegida)
                .sorted(ORDEN_PLANES)
                .toList());
        return "admin-catalogo-plataforma";
    }

    @PostMapping("/admin/planes/{planId}")
    public String actualizarPlan(
            @PathVariable String planId,
            @RequestParam BigDecimal precio,
            @RequestParam(defaultValue = "false") boolean activo,
            RedirectAttributes redirectAttributes) {
        try {
            PlanStreaming plan = catalogo.actualizarPlan(planId, precio, activo);
            redirectAttributes.addFlashAttribute("mensaje", "Plan actualizado: "
                    + plan.getPlataforma().getNombre() + " · " + plan.getNombre() + ".");
            return "redirect:/admin/catalogo/" + plan.getPlataforma().name();
        } catch (IllegalArgumentException exception) {
            redirectAttributes.addFlashAttribute("error", exception.getMessage());
            String plataforma = planId.contains("-") ? planId.substring(0, planId.indexOf('-')) : "";
            return parsearPlataforma(plataforma) != null
                    ? "redirect:/admin/catalogo/" + plataforma
                    : "redirect:/admin/catalogo";
        }
    }

    // ------------------------------------------------------------------ compras

    @GetMapping("/admin/compras")
    public String listaCompras(
            @AuthenticationPrincipal AuthenticatedIdentity identity,
            Authentication authentication,
            @RequestAttribute("_csrf") CsrfToken csrfToken,
            Model model) {
        base(model, identity, authentication, csrfToken);
        model.addAttribute("compras", compras.findTop100ByOrderByFechaDesc());
        return "admin-compras";
    }

    @PostMapping("/admin/compras/{operacionId}/reenviar")
    public String reenviarCodigo(@PathVariable String operacionId, RedirectAttributes redirectAttributes) {
        if (compras.findById(operacionId).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        EntregaCodigoService.Resultado resultado = entrega.reenviarPorAdministrador(operacionId);
        switch (resultado) {
            case ENVIADO -> redirectAttributes.addFlashAttribute("mensaje",
                    "Código reenviado. El código anterior dejó de funcionar.");
            case FALLIDO -> redirectAttributes.addFlashAttribute("error",
                    "No se pudo enviar el correo. Revisa el servicio Correo e inténtalo otra vez.");
            case OMITIDO -> redirectAttributes.addFlashAttribute("error",
                    "Solo se puede reenviar el código de compras pagadas que aún no se activaron.");
        }
        return "redirect:/admin/compras";
    }

    // ------------------------------------------------------------------ apoyo

    private void base(Model model, AuthenticatedIdentity identity, Authentication authentication,
            CsrfToken csrfToken) {
        csrfToken.getToken();
        model.addAttribute("_csrf", csrfToken);
        model.addAttribute("identity", identity);
        model.addAttribute("rolEtiqueta", RolesStreaming.etiqueta(authentication));
        model.addAttribute("ahora", LocalDateTime.now(clock));
        model.addAttribute("etiquetasCompra", EstadosVista.ETIQUETAS_COMPRA);
        model.addAttribute("clasesCompra", EstadosVista.CLASES_COMPRA);
        model.addAttribute("etiquetasCorreo", EstadosVista.ETIQUETAS_CORREO);
        model.addAttribute("portalUrl", portalUrl);
    }

    private static long contar(List<CompraStreaming> lista, String... estados) {
        List<String> buscados = List.of(estados);
        return lista.stream().filter(compra -> buscados.contains(compra.getEstado())).count();
    }

    private static PlataformaStreaming parsearPlataforma(String texto) {
        if (texto == null || texto.isBlank()) {
            return null;
        }
        try {
            return PlataformaStreaming.valueOf(texto.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }
}
