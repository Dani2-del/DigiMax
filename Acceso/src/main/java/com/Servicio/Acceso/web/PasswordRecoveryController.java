package com.Servicio.Acceso.web;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;

@Controller
public class PasswordRecoveryController {

    private final String securityUrl;

    public PasswordRecoveryController(@Value("${app.services.seguridad-url:http://localhost:8088}") String securityUrl) {
        this.securityUrl = securityUrl;
    }

    @GetMapping({"/olvido-password", "/verificar-codigo-recuperar-password", "/restablecer-password"})
    public String recoveryPages() {
        return "redirect:" + securityUrl + "/recovery";
    }

    @PostMapping({"/olvido-password", "/validar-codigo-restablecimiento", "/confirmar-restablecimiento"})
    public String recoveryActions() {
        return "redirect:" + securityUrl + "/recovery";
    }
}
