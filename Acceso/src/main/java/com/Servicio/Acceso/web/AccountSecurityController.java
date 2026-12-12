package com.Servicio.Acceso.web;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;

@Controller
public class AccountSecurityController {

    private final String seguridadUrl;

    public AccountSecurityController(
            @Value("${app.services.seguridad-url:http://localhost:8088}") String seguridadUrl) {
        this.seguridadUrl = seguridadUrl;
    }

    @GetMapping({"/cuenta/seguridad", "/cuenta/seguridad/verificar", "/cuenta/cambiar-password"})
    public String passwordSettings() {
        return "redirect:" + seguridadUrl + "/account/password";
    }

    @PostMapping({"/cuenta/seguridad", "/cuenta/seguridad/verificar", "/cuenta/cambiar-password"})
    public String passwordSettingsPost() {
        return "redirect:" + seguridadUrl + "/account/password";
    }
}
