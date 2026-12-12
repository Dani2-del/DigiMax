package com.Servicio.Comunicaciones.web;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestAttribute;

import com.Servicio.Comunicaciones.security.AuthenticatedIdentity;

@Controller
public class InboxController {

    private final String accesoUrl;

    public InboxController(@Value("${app.acceso.base-url}") String accesoUrl) {
        this.accesoUrl = accesoUrl;
    }

    @GetMapping("/")
    public String inbox(@AuthenticationPrincipal AuthenticatedIdentity identity,
            @RequestAttribute("_csrf") CsrfToken csrf, Model model) {
        csrf.getToken();
        model.addAttribute("identity", identity);
        String accountName = identity.name() == null || identity.name().isBlank()
                ? identity.email() : identity.name();
        model.addAttribute("accountName", accountName);
        model.addAttribute("csrf", csrf);
        model.addAttribute("accesoUrl", accesoUrl);
        return "communications/inbox";
    }
}
