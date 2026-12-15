package com.Juegos.Juegos;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
public class PreviewController {

    private final String portalUrl;

    public PreviewController(@Value("${app.portal-url}") String portalUrl) {
        this.portalUrl = portalUrl;
    }

    @GetMapping("/")
    public String inicio(Model model) {
        model.addAttribute("portalUrl", portalUrl);
        model.addAttribute("serviceName", "Tarjetas de juegos");
        model.addAttribute("description", "Estamos preparando opciones para recargar y disfrutar contenido de tus juegos favoritos.");
        model.addAttribute("symbol", "✦");
        model.addAttribute("themeClass", "preview-page preview-juegos");
        return "index";
    }
}
