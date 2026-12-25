package com.Juegos.Juegos.web;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import com.Juegos.Juegos.model.CategoriaJuego;
import com.Juegos.Juegos.model.PlataformaJuego;
import com.Juegos.Juegos.model.TipoProductoJuego;
import com.Juegos.Juegos.security.AuthenticatedIdentity;
import com.Juegos.Juegos.service.CatalogoJuegosService;
import com.Juegos.Juegos.service.ReporteComprasJuegosExcelService;

@Controller
public class ModeradorJuegosController {
    private static final MediaType XLSX = MediaType.parseMediaType(
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
    private final CatalogoJuegosService catalogo;
    private final ReporteComprasJuegosExcelService reportes;
    private final Clock clock;
    private final String portalUrl;

    public ModeradorJuegosController(CatalogoJuegosService catalogo,
            ReporteComprasJuegosExcelService reportes, Clock clock,
            @Value("${app.portal-url}") String portalUrl) {
        this.catalogo = catalogo;
        this.reportes = reportes;
        this.clock = clock;
        this.portalUrl = portalUrl;
    }

    @GetMapping("/moderador")
    public String panel(@AuthenticationPrincipal AuthenticatedIdentity identity,
            @RequestAttribute("_csrf") CsrfToken csrf, Model model) {
        csrf.getToken();
        model.addAttribute("_csrf", csrf);
        model.addAttribute("identity", identity);
        model.addAttribute("ahora", LocalDateTime.now(clock));
        model.addAttribute("categorias", CategoriaJuego.values());
        model.addAttribute("plataformas", PlataformaJuego.values());
        model.addAttribute("juegos", catalogo.todas().stream()
                .filter(producto -> producto.getTipoProducto() == TipoProductoJuego.JUEGO_DIGITAL).toList());
        model.addAttribute("portalUrl", portalUrl);
        return "moderador-juegos";
    }

    @PostMapping("/moderador/juegos")
    public String agregarJuego(@RequestParam String nombre, @RequestParam String descripcion,
            @RequestParam PlataformaJuego plataforma, @RequestParam CategoriaJuego categoria,
            @RequestParam BigDecimal precioCop, @RequestParam("portada") MultipartFile portada,
            RedirectAttributes redirect) {
        try {
            var producto = catalogo.agregarJuego(nombre, descripcion, plataforma, categoria, precioCop,
                    portada.getBytes(), portada.getContentType());
            redirect.addFlashAttribute("mensaje", "Se agregó “" + producto.getNombre() + "” al catálogo.");
        } catch (IllegalArgumentException exception) {
            redirect.addFlashAttribute("error", exception.getMessage());
        } catch (IOException exception) {
            redirect.addFlashAttribute("error", "No se pudo leer la imagen seleccionada.");
        }
        return "redirect:/moderador#agregar-juego";
    }

    @GetMapping("/moderador/reportes/compras.xlsx")
    public ResponseEntity<byte[]> reporte(@RequestParam(required = false) PlataformaJuego plataforma,
            @RequestParam(required = false) String juego,
            @RequestParam(required = false) CategoriaJuego categoria) {
        byte[] contenido = reportes.generar(plataforma, juego, categoria);
        return ResponseEntity.ok()
                .contentType(XLSX)
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"reporte-compras-juegos.xlsx\"")
                .body(contenido);
    }
}
