package com.Juegos.Juegos.web;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import com.Juegos.Juegos.security.AuthenticatedIdentity;
import com.Juegos.Juegos.service.CatalogoJuegosService;
import com.Juegos.Juegos.repository.CompraJuegoRepository;

@Controller
public class AdminJuegosController {
    private final CatalogoJuegosService catalogo;
    private final CompraJuegoRepository compras;
    private final Clock clock;
    private final String portalUrl;

    public AdminJuegosController(CatalogoJuegosService catalogo, CompraJuegoRepository compras, Clock clock,
            @Value("${app.portal-url}") String portalUrl) {
        this.catalogo = catalogo;
        this.compras = compras;
        this.clock = clock;
        this.portalUrl = portalUrl;
    }

    @GetMapping("/admin")
    public String panel(@AuthenticationPrincipal AuthenticatedIdentity identity,
            @RequestAttribute("_csrf") CsrfToken csrf, Model model) {
        csrf.getToken();
        var recientes = compras.findTop100ByOrderByFechaDesc();
        model.addAttribute("_csrf", csrf);
        model.addAttribute("identity", identity);
        model.addAttribute("ahora", LocalDateTime.now(clock));
        model.addAttribute("tarjetas", catalogo.todas());
        model.addAttribute("compras", recientes);
        model.addAttribute("comprasRecientes", recientes.size());
        model.addAttribute("pagadas", recientes.stream().filter(c -> "PAGADA".equals(c.getEstado())).count());
        model.addAttribute("pendientes", recientes.stream().filter(c -> "PAGO_PENDIENTE".equals(c.getEstado())
                || "PROCESANDO".equals(c.getEstado())).count());
        model.addAttribute("portalUrl", portalUrl);
        return "admin-juegos";
    }

    @PostMapping("/admin/productos/{id}")
    public String actualizar(@PathVariable String id, @RequestParam BigDecimal precioCop,
            @RequestParam(defaultValue = "false") boolean activo, RedirectAttributes redirect) {
        try {
            var tarjeta = catalogo.actualizar(id, precioCop, activo);
            redirect.addFlashAttribute("mensaje", "Tarjeta actualizada: " + tarjeta.getNombre());
        } catch (IllegalArgumentException exception) {
            redirect.addFlashAttribute("error", exception.getMessage());
        }
        return "redirect:/admin#catalogo";
    }
}
