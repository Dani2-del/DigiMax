package com.Streaming.Streaming;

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
        model.addAttribute("serviceName", "Servicios de streaming");
        model.addAttribute("description", "Estamos preparando un espacio para explorar plataformas y opciones de entretenimiento.");
        model.addAttribute("symbol", "▶");
        model.addAttribute("themeClass", "preview-page preview-streaming");
        return "index";
    }
}
