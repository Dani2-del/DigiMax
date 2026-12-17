package com.Streaming.Streaming.web;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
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
import com.Streaming.Streaming.repository.CompraStreamingRepository;
import com.Streaming.Streaming.security.AuthenticatedIdentity;
import com.Streaming.Streaming.service.CatalogoService;
import com.Streaming.Streaming.service.EntregaCodigoService;

/** Panel de administración: ajusta precios, activa o desactiva planes y reenvía códigos. */
@Controller
public class AdminStreamingController {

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

    @GetMapping("/admin")
    public String panel(
            @AuthenticationPrincipal AuthenticatedIdentity identity,
            @RequestAttribute("_csrf") CsrfToken csrfToken,
            Model model) {
        csrfToken.getToken();
        List<CompraStreaming> ultimas = compras.findTop100ByOrderByFechaDesc();
        List<PlanStreaming> planes = catalogo.todosLosPlanes();
        model.addAttribute("_csrf", csrfToken);
        model.addAttribute("identity", identity);
        model.addAttribute("planes", planes);
        model.addAttribute("compras", ultimas);
        model.addAttribute("ahora", LocalDateTime.now(clock));
        model.addAttribute("ingresosAprobados", ultimas.stream()
                .filter(compra -> CompraStreaming.STATUS_PAID.equals(compra.getEstado())
                        || CompraStreaming.STATUS_ACTIVATED.equals(compra.getEstado()))
                .map(CompraStreaming::getMonto)
                .reduce(BigDecimal.ZERO, BigDecimal::add));
        model.addAttribute("conteoPorEstado", ultimas.stream()
                .collect(Collectors.groupingBy(CompraStreaming::getEstado, Collectors.counting())));
        model.addAttribute("etiquetasCompra", EstadosVista.ETIQUETAS_COMPRA);
        model.addAttribute("clasesCompra", EstadosVista.CLASES_COMPRA);
        model.addAttribute("etiquetasCorreo", EstadosVista.ETIQUETAS_CORREO);
        model.addAttribute("portalUrl", portalUrl);
        return "admin-streaming";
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
        } catch (IllegalArgumentException exception) {
            redirectAttributes.addFlashAttribute("error", exception.getMessage());
        }
        return "redirect:/admin";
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
        return "redirect:/admin";
    }
}
