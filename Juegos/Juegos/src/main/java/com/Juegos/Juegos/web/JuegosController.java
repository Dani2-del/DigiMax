package com.Juegos.Juegos.web;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import com.Juegos.Juegos.model.CompraJuego;
import com.Juegos.Juegos.model.CategoriaJuego;
import com.Juegos.Juegos.model.PlataformaJuego;
import com.Juegos.Juegos.model.TarjetaJuego;
import com.Juegos.Juegos.model.TipoProductoJuego;
import com.Juegos.Juegos.security.AuthenticatedIdentity;
import com.Juegos.Juegos.service.CatalogoJuegosService;
import com.Juegos.Juegos.service.ComprasJuegosService;

@Controller
public class JuegosController {
    private final CatalogoJuegosService catalogo;
    private final ComprasJuegosService compras;
    private final Clock clock;
    private final String portalUrl;
    private final String accesoUrl;

    public JuegosController(CatalogoJuegosService catalogo, ComprasJuegosService compras, Clock clock,
            @Value("${app.portal-url}") String portalUrl,
            @Value("${app.acceso.base-url}") String accesoUrl) {
        this.catalogo = catalogo;
        this.compras = compras;
        this.clock = clock;
        this.portalUrl = portalUrl;
        this.accesoUrl = accesoUrl;
    }

    @GetMapping("/")
    public String inicio(@AuthenticationPrincipal AuthenticatedIdentity identity,
            @RequestAttribute("_csrf") CsrfToken csrf, Model model) {
        csrf.getToken();
        List<TarjetaJuego> tarjetas = catalogo.activas();
        Map<String, List<TarjetaJuego>> porTipo = new HashMap<>();
        for (TipoProductoJuego tipo : TipoProductoJuego.values()) {
            porTipo.put(tipo.name(), tarjetas.stream()
                    .filter(producto -> producto.getTipoProducto() == tipo).toList());
        }
        model.addAttribute("_csrf", csrf);
        model.addAttribute("identity", identity);
        model.addAttribute("tiposProducto", TipoProductoJuego.values());
        model.addAttribute("categorias", CategoriaJuego.values());
        model.addAttribute("plataformas", PlataformaJuego.values());
        model.addAttribute("tarjetas", tarjetas);
        model.addAttribute("productosPorTipo", porTipo);
        model.addAttribute("operaciones", tarjetas.stream().collect(Collectors.toMap(
                TarjetaJuego::getId, ignored -> UUID.randomUUID().toString())));
        model.addAttribute("compras", compras.historial(identity.id()));
        model.addAttribute("ahora", LocalDateTime.now(clock));
        model.addAttribute("portalUrl", portalUrl);
        model.addAttribute("accesoUrl", accesoUrl);
        return "tienda-juegos";
    }

    @GetMapping("/imagenes/juegos/{id}")
    public ResponseEntity<byte[]> imagen(@PathVariable String id) {
        return catalogo.buscar(id)
                .filter(producto -> producto.getImagenBytes() != null && producto.getImagenContentType() != null)
                .map(producto -> ResponseEntity.ok()
                        .contentType(MediaType.parseMediaType(producto.getImagenContentType()))
                        .body(producto.getImagenBytes()))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @PostMapping("/comprar")
    public String comprar(@AuthenticationPrincipal AuthenticatedIdentity identity,
            @RequestParam String productoId, @RequestParam String operationId,
            RedirectAttributes redirect) {
        try {
            CompraJuego compra = compras.comprar(identity.id(), identity.email(), productoId, operationId);
            return "redirect:/compras/" + compra.getOperacionId();
        } catch (IllegalArgumentException | IllegalStateException exception) {
            redirect.addFlashAttribute("error", exception.getMessage());
        } catch (ResourceAccessException exception) {
            redirect.addFlashAttribute("error", "Pagos no está disponible. La compra quedó registrada y se revisará automáticamente; consulta el historial antes de volver a intentarlo.");
        } catch (RestClientResponseException exception) {
            redirect.addFlashAttribute("error", "Pagos respondió con HTTP " + exception.getStatusCode().value()
                    + ". Consulta el estado de la compra antes de intentarlo de nuevo.");
        }
        return "redirect:/#catalogo";
    }

    @GetMapping("/compras/{id}")
    public String resultado(@AuthenticationPrincipal AuthenticatedIdentity identity, @PathVariable String id,
            @RequestAttribute("_csrf") CsrfToken csrf, Model model) {
        CompraJuego compra = buscar(identity, id);
        csrf.getToken();
        model.addAttribute("_csrf", csrf);
        model.addAttribute("identity", identity);
        model.addAttribute("compra", compra);
        model.addAttribute("pendiente", CompraJuego.PROCESSING.equals(compra.getEstado())
                || CompraJuego.PENDING.equals(compra.getEstado()));
        model.addAttribute("pagada", CompraJuego.PAID.equals(compra.getEstado()));
        model.addAttribute("rechazada", CompraJuego.REJECTED.equals(compra.getEstado()));
        model.addAttribute("portalUrl", portalUrl);
        return "resultado-compra-juego";
    }

    @PostMapping("/compras/{id}/actualizar")
    public String actualizar(@AuthenticationPrincipal AuthenticatedIdentity identity, @PathVariable String id,
            RedirectAttributes redirect) {
        try {
            compras.refrescar(identity.id(), id);
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        } catch (ResourceAccessException | RestClientResponseException exception) {
            redirect.addFlashAttribute("error", "No pudimos consultar Pagos. La compra conserva su estado.");
        } catch (IllegalStateException exception) {
            redirect.addFlashAttribute("error", exception.getMessage());
        }
        return "redirect:/compras/" + id;
    }

    private CompraJuego buscar(AuthenticatedIdentity identity, String id) {
        try { return compras.buscar(identity.id(), id); }
        catch (IllegalArgumentException exception) { throw new ResponseStatusException(HttpStatus.NOT_FOUND); }
    }
}
