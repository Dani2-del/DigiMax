package com.Servicio.Acceso.web;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.security.core.Authentication;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import com.Servicio.Acceso.model.Usuario;
import com.Servicio.Acceso.repository.UsuarioRepository;

@Controller
public class ServiciosController {

    private static final String MFA_RECOMMENDATION_DISMISSED = "mfaRecommendationDismissed";

    private final String transporteUrl;
    private final String recargasUrl;
    private final String billeteraUrl;
    private final String seguridadUrl;
    private final String comunicacionesUrl;
    private final String streamingUrl;
    private final String transferenciaUrl;
    private final String juegosUrl;
    private final UsuarioRepository usuarios;

    public ServiciosController(
            @Value("${app.services.transporte-url}") String transporteUrl,
            @Value("${app.services.recargas-url}") String recargasUrl,
            @Value("${app.services.billetera-url}") String billeteraUrl,
            @Value("${app.services.seguridad-url:http://localhost:8088}") String seguridadUrl,
            @Value("${app.services.comunicaciones-url:http://localhost:8089}") String comunicacionesUrl,
            @Value("${app.services.streaming-url:http://localhost:8091}") String streamingUrl,
            @Value("${app.services.transferencia-url:http://localhost:8090}") String transferenciaUrl,
            @Value("${app.services.juegos-url:http://localhost:8092}") String juegosUrl,
            UsuarioRepository usuarios) {
        this.transporteUrl = transporteUrl;
        this.recargasUrl = recargasUrl;
        this.billeteraUrl = billeteraUrl;
        this.seguridadUrl = seguridadUrl;
        this.comunicacionesUrl = comunicacionesUrl;
        this.streamingUrl = streamingUrl;
        this.transferenciaUrl = transferenciaUrl;
        this.juegosUrl = juegosUrl;
        this.usuarios = usuarios;
    }

    @GetMapping("/servicios")
    public String servicios(Model model, Authentication authentication, HttpServletRequest request,
            HttpSession session) {
        Object csrfAttribute = request.getAttribute(CsrfToken.class.getName());
        if (csrfAttribute instanceof CsrfToken csrfToken) {
            csrfToken.getToken();
        }
        model.addAttribute("transporteUrl", transporteUrl);
        model.addAttribute("recargasUrl", recargasUrl);
        model.addAttribute("billeteraUrl", billeteraUrl);
        model.addAttribute("seguridadUrl", seguridadUrl);
        model.addAttribute("comunicacionesUrl", comunicacionesUrl);
        model.addAttribute("streamingUrl", streamingUrl);
        model.addAttribute("transferenciaUrl", transferenciaUrl);
        model.addAttribute("juegosUrl", juegosUrl);
        Usuario usuario = usuarios.findByCorreoIgnoreCase(authentication.getName()).orElse(null);
        model.addAttribute("usuarioId", usuario != null ? usuario.getId() : authentication.getName());
        String nombreCuenta = java.util.Optional.ofNullable(usuario)
                .map(Usuario::getNombre)
                .filter(StringUtils::hasText)
                .orElse(authentication.getName());
        model.addAttribute("nombreCuenta", nombreCuenta);
        model.addAttribute("avatarData", usuario != null ? usuario.getAvatarData() : null);
        model.addAttribute("mostrarAvisoMfa", usuario != null && !usuario.isMfaEnabled()
                && !Boolean.TRUE.equals(session.getAttribute(MFA_RECOMMENDATION_DISMISSED)));
        model.addAttribute("esAdministradorGlobal", authentication.getAuthorities().stream()
                .anyMatch(authority -> "ROLE_ADMIN".equals(authority.getAuthority())));
        return "servicios";
    }

    @PostMapping("/servicios/omitir-recomendacion-mfa")
    public String omitirRecomendacionMfa(HttpSession session) {
        session.setAttribute(MFA_RECOMMENDATION_DISMISSED, true);
        return "redirect:/servicios";
    }
}
