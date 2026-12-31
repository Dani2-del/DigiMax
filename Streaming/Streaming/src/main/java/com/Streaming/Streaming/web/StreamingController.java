package com.Streaming.Streaming.web;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Value;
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
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import com.Streaming.Streaming.model.CompraStreaming;
import com.Streaming.Streaming.model.PlanStreaming;
import com.Streaming.Streaming.model.PlataformaStreaming;
import com.Streaming.Streaming.security.AuthenticatedIdentity;
import com.Streaming.Streaming.security.RolesStreaming;
import com.Streaming.Streaming.service.ActivacionService;
import com.Streaming.Streaming.service.CatalogoService;
import com.Streaming.Streaming.service.ComprasService;
import com.Streaming.Streaming.service.EntregaCodigoService;

@Controller
public class StreamingController {

    private static final DateTimeFormatter FECHA = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final int LONGITUD_MAXIMA_CODIGO = 64;

    private final CatalogoService catalogo;
    private final ComprasService compras;
    private final ActivacionService activacion;
    private final EntregaCodigoService entrega;
    private final Clock clock;
    private final String portalUrl;
    private final String accesoUrl;

    public StreamingController(
            CatalogoService catalogo,
            ComprasService compras,
            ActivacionService activacion,
            EntregaCodigoService entrega,
            Clock clock,
            @Value("${app.portal-url}") String portalUrl,
            @Value("${app.acceso.base-url}") String accesoUrl) {
        this.catalogo = catalogo;
        this.compras = compras;
        this.activacion = activacion;
        this.entrega = entrega;
        this.clock = clock;
        this.portalUrl = portalUrl;
        this.accesoUrl = accesoUrl;
    }

    @GetMapping("/")
    public String inicio(
            @AuthenticationPrincipal AuthenticatedIdentity identity,
            Authentication authentication,
            @RequestAttribute("_csrf") CsrfToken csrfToken,
            Model model) {
        csrfToken.getToken();
        LocalDateTime ahora = LocalDateTime.now(clock);
        Map<PlataformaStreaming, List<PlanStreaming>> planes = catalogo.planesActivosPorPlataforma();
        List<CompraStreaming> historial = compras.historialDelUsuario(identity.id());

        model.addAttribute("_csrf", csrfToken);
        model.addAttribute("identity", identity);
        model.addAttribute("puedeAdministrar", RolesStreaming.puedeAdministrar(authentication));
        model.addAttribute("rolEtiqueta", RolesStreaming.etiqueta(authentication));
        model.addAttribute("resumenes", resumenes(planes));
        model.addAttribute("compras", historial);
        model.addAttribute("suscripciones", historial.stream()
                .filter(compra -> CompraStreaming.STATUS_ACTIVATED.equals(compra.getEstado()))
                .sorted(Comparator.comparing(CompraStreaming::getVenceEn,
                        Comparator.nullsLast(Comparator.reverseOrder())))
                .toList());
        model.addAttribute("ahora", ahora);
        agregarEtiquetas(model);
        model.addAttribute("portalUrl", portalUrl);
        model.addAttribute("accesoUrl", accesoUrl);
        return "servicio-streaming";
    }

    /** Catálogo completo: todas las plataformas con todos los planes que se ofrecen. */
    @GetMapping("/catalogo")
    public String catalogo(
            @AuthenticationPrincipal AuthenticatedIdentity identity,
            @RequestAttribute("_csrf") CsrfToken csrfToken,
            Model model) {
        csrfToken.getToken();
        Map<PlataformaStreaming, List<PlanStreaming>> planes = catalogo.planesActivosPorPlataforma();
        model.addAttribute("_csrf", csrfToken);
        model.addAttribute("identity", identity);
        model.addAttribute("plataformas", PlataformaStreaming.values());
        model.addAttribute("planesPorPlataforma", planes);
        // Un identificador por plan: si el formulario se envía dos veces, la compra no se duplica.
        model.addAttribute("operationIds", planes.values().stream()
                .flatMap(List::stream)
                .collect(Collectors.toMap(PlanStreaming::getId, ignored -> UUID.randomUUID().toString())));
        model.addAttribute("portalUrl", portalUrl);
        model.addAttribute("accesoUrl", accesoUrl);
        return "catalogo";
    }

    /** Los planes de una plataforma, con el botón de compra. */
    @GetMapping("/catalogo/{plataforma}")
    public String catalogoPlataforma(
            @PathVariable String plataforma,
            @AuthenticationPrincipal AuthenticatedIdentity identity,
            @RequestAttribute("_csrf") CsrfToken csrfToken,
            RedirectAttributes redirectAttributes,
            Model model) {
        PlataformaStreaming elegida = buscarPlataforma(plataforma);
        List<PlanStreaming> planes = elegida == null
                ? List.of() : catalogo.planesActivosPorPlataforma().getOrDefault(elegida, List.of());
        if (planes.isEmpty()) {
            redirectAttributes.addFlashAttribute("error", "Esa plataforma no tiene planes disponibles por ahora.");
            return "redirect:/catalogo";
        }
        csrfToken.getToken();
        model.addAttribute("_csrf", csrfToken);
        model.addAttribute("identity", identity);
        model.addAttribute("plataforma", elegida);
        model.addAttribute("planes", planes);
        // Un identificador por plan: si el formulario se envía dos veces, la compra no se duplica.
        model.addAttribute("operationIds", planes.stream()
                .collect(Collectors.toMap(PlanStreaming::getId, ignored -> UUID.randomUUID().toString())));
        model.addAttribute("portalUrl", portalUrl);
        model.addAttribute("accesoUrl", accesoUrl);
        return "catalogo-plataforma";
    }

    @PostMapping("/comprar")
    public String comprar(
            @AuthenticationPrincipal AuthenticatedIdentity identity,
            @RequestParam String planId,
            @RequestParam String operationId,
            @RequestParam(defaultValue = "false") boolean confirmaVerificacion,
            @RequestParam(defaultValue = "") String plataforma,
            RedirectAttributes redirectAttributes) {
        try {
            CompraStreaming compra = compras.solicitarCompra(
                    identity.id(), identity.name(), identity.email(), planId, operationId, confirmaVerificacion);
            return "redirect:/compras/" + compra.getOperacionId();
        } catch (IllegalArgumentException exception) {
            redirectAttributes.addFlashAttribute("error", exception.getMessage());
        } catch (ResourceAccessException exception) {
            redirectAttributes.addFlashAttribute("error",
                    "Pagos no está disponible por ahora. Tu compra quedó registrada y se confirmará "
                            + "automáticamente cuando el servicio responda; no vuelvas a pagarla.");
        } catch (RestClientResponseException exception) {
            redirectAttributes.addFlashAttribute("error", "Pagos respondió con un error (HTTP "
                    + exception.getStatusCode().value() + "). Tu compra quedó pendiente; revisa su estado "
                    + "en tu historial antes de intentarlo de nuevo.");
        } catch (IllegalStateException exception) {
            redirectAttributes.addFlashAttribute("error", exception.getMessage());
        }
        PlataformaStreaming origen = buscarPlataforma(plataforma);
        return origen != null ? "redirect:/catalogo/" + origen.name() : "redirect:/#compras";
    }

    @GetMapping("/compras/{operacionId}")
    public String resultado(
            @AuthenticationPrincipal AuthenticatedIdentity identity,
            @PathVariable String operacionId,
            @RequestAttribute("_csrf") CsrfToken csrfToken,
            Model model) {
        CompraStreaming compra = buscar(identity, operacionId);
        boolean pendiente = CompraStreaming.STATUS_PROCESSING.equals(compra.getEstado())
                || CompraStreaming.STATUS_PAYMENT_PENDING.equals(compra.getEstado());
        boolean pagada = CompraStreaming.STATUS_PAID.equals(compra.getEstado())
                || CompraStreaming.STATUS_ACTIVATED.equals(compra.getEstado());
        csrfToken.getToken();
        model.addAttribute("_csrf", csrfToken);
        model.addAttribute("identity", identity);
        model.addAttribute("compra", compra);
        model.addAttribute("pendiente", pendiente);
        model.addAttribute("cargando", pendiente);
        model.addAttribute("pagada", pagada);
        model.addAttribute("activada", CompraStreaming.STATUS_ACTIVATED.equals(compra.getEstado()));
        model.addAttribute("rechazada", CompraStreaming.STATUS_REJECTED.equals(compra.getEstado()));
        model.addAttribute("portalUrl", portalUrl);
        agregarEtiquetas(model);
        return "resultado-compra";
    }

    @PostMapping("/compras/{operacionId}/actualizar")
    public String actualizar(
            @AuthenticationPrincipal AuthenticatedIdentity identity,
            @PathVariable String operacionId,
            RedirectAttributes redirectAttributes) {
        try {
            compras.refrescar(identity.id(), operacionId);
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        } catch (ResourceAccessException | RestClientResponseException exception) {
            redirectAttributes.addFlashAttribute("error",
                    "No pudimos consultar Pagos. Tu compra conserva su estado; inténtalo de nuevo en unos segundos.");
        } catch (IllegalStateException exception) {
            redirectAttributes.addFlashAttribute("error", exception.getMessage());
        }
        return "redirect:/compras/" + operacionId;
    }

    @PostMapping("/compras/{operacionId}/reenviar")
    public String reenviar(
            @AuthenticationPrincipal AuthenticatedIdentity identity,
            @PathVariable String operacionId,
            RedirectAttributes redirectAttributes) {
        try {
            EntregaCodigoService.Resultado resultado = entrega.reenviarPorUsuario(identity.id(), operacionId);
            switch (resultado) {
                case ENVIADO -> redirectAttributes.addFlashAttribute("mensaje",
                        "Te enviamos un código nuevo a tu correo. El anterior dejó de funcionar.");
                case FALLIDO -> redirectAttributes.addFlashAttribute("error",
                        "No pudimos enviar el correo ahora. Lo reintentaremos automáticamente.");
                case OMITIDO -> redirectAttributes.addFlashAttribute("error",
                        "Todavía no puedes pedir otro código. Espera un par de minutos y revisa también tu "
                                + "carpeta de spam.");
            }
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        return "redirect:/compras/" + operacionId;
    }

    @PostMapping("/activar")
    public String activar(
            @AuthenticationPrincipal AuthenticatedIdentity identity,
            @RequestParam String codigo,
            RedirectAttributes redirectAttributes) {
        if (codigo.length() > LONGITUD_MAXIMA_CODIGO) {
            redirectAttributes.addFlashAttribute("error", ActivacionService.MENSAJE_CODIGO_INVALIDO);
            return "redirect:/#activar";
        }
        try {
            CompraStreaming activada = activacion.activar(identity.id(), codigo);
            redirectAttributes.addFlashAttribute("mensaje", "¡Listo! Activamos "
                    + activada.getPlataforma().getNombre() + " · " + activada.getPlanNombre()
                    + ". Estará vigente hasta el " + activada.getVenceEn().format(FECHA) + ".");
            return "redirect:/#suscripciones";
        } catch (ActivacionService.ActivacionBloqueadaException | IllegalArgumentException exception) {
            redirectAttributes.addFlashAttribute("error", exception.getMessage());
            return "redirect:/#activar";
        }
    }

    private CompraStreaming buscar(AuthenticatedIdentity identity, String operacionId) {
        try {
            return compras.buscarDelUsuario(identity.id(), operacionId);
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
    }

    private static void agregarEtiquetas(Model model) {
        model.addAttribute("etiquetasCompra", EstadosVista.ETIQUETAS_COMPRA);
        model.addAttribute("clasesCompra", EstadosVista.CLASES_COMPRA);
        model.addAttribute("etiquetasCorreo", EstadosVista.ETIQUETAS_CORREO);
    }

    /** Tarjeta de plataforma del catálogo: cuántos planes tiene y desde qué precio mensual. */
    public record ResumenCatalogo(PlataformaStreaming plataforma, int planes, BigDecimal desde) {
    }

    private static List<ResumenCatalogo> resumenes(Map<PlataformaStreaming, List<PlanStreaming>> planes) {
        return planes.entrySet().stream()
                .map(entrada -> new ResumenCatalogo(entrada.getKey(), entrada.getValue().size(),
                        entrada.getValue().stream()
                                .filter(plan -> !plan.isAnual())
                                .map(PlanStreaming::getPrecio)
                                .min(Comparator.naturalOrder())
                                .orElse(null)))
                .toList();
    }

    private static PlataformaStreaming buscarPlataforma(String texto) {
        if (texto == null || texto.isBlank()) {
            return null;
        }
        for (PlataformaStreaming candidata : PlataformaStreaming.values()) {
            if (candidata.name().equalsIgnoreCase(texto.trim())) {
                return candidata;
            }
        }
        return null;
    }
}
