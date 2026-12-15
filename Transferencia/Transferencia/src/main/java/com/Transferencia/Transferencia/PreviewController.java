package com.Transferencia.Transferencia;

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
        model.addAttribute("serviceName", "Transferir a otros bancos");
        model.addAttribute("description", "Estamos preparando una forma sencilla de enviar dinero a otras entidades desde Digitrans.");
        model.addAttribute("symbol", "⇄");
        model.addAttribute("themeClass", "preview-page preview-transferencia");
        return "index";
    }
}
