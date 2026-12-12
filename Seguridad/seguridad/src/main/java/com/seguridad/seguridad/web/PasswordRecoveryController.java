package com.seguridad.seguridad.web;

import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.client.RestClientException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import com.seguridad.seguridad.service.AccountSecurityClient;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;

@Controller
public class PasswordRecoveryController {

    private static final String EMAIL = "securityRecoveryEmail";
    private static final String CODE = "securityRecoveryCode";
    private static final int LIMIT = 10;
    private static final long WINDOW_SECONDS = 900;
    private static final ConcurrentHashMap<String, Window> REQUESTS = new ConcurrentHashMap<>();

    private final AccountSecurityClient access;
    private final String accessUrl;

    public PasswordRecoveryController(AccountSecurityClient access,
            @Value("${app.acceso.base-url}") String accessUrl) {
        this.access = access;
        this.accessUrl = accessUrl;
    }

    @GetMapping("/recovery")
    public String start(@RequestAttribute("_csrf") CsrfToken csrf, Model model) {
        model.addAttribute("csrf", csrf);
        model.addAttribute("accesoUrl", accessUrl);
        return "security/recovery-request";
    }

    @PostMapping("/recovery/request")
    public String request(@RequestParam(name = "email", defaultValue = "") String email,
            HttpServletRequest request, HttpSession session, RedirectAttributes redirect) {
        if (!allowed(request, "request")) {
            redirect.addFlashAttribute("error", "Demasiadas solicitudes. Espera unos minutos e inténtalo otra vez.");
            return "redirect:/recovery";
        }
        String normalized = email.trim().toLowerCase(java.util.Locale.ROOT);
        if (!StringUtils.hasText(normalized) || normalized.length() > 254 || !normalized.contains("@")) {
            redirect.addFlashAttribute("error", "Ingresa un correo válido.");
            return "redirect:/recovery";
        }
        try {
            access.requestRecovery(normalized);
            session.setAttribute(EMAIL, normalized);
            redirect.addFlashAttribute("message",
                    "Si existe una cuenta con ese correo, recibirás un código de recuperación.");
            return "redirect:/recovery/verify";
        } catch (RestClientException | IllegalStateException exception) {
            redirect.addFlashAttribute("error", "No se pudo procesar la solicitud. Inténtalo más tarde.");
            return "redirect:/recovery";
        }
    }

    @GetMapping("/recovery/verify")
    public String verifyPage(HttpSession session, @RequestAttribute("_csrf") CsrfToken csrf, Model model) {
        if (!(session.getAttribute(EMAIL) instanceof String)) return "redirect:/recovery";
        model.addAttribute("csrf", csrf);
        return "security/recovery-verify";
    }

    @PostMapping("/recovery/verify")
    public String verify(@RequestParam(name = "code", defaultValue = "") String code,
            HttpServletRequest request, HttpSession session, RedirectAttributes redirect) {
        if (!allowed(request, "verify")) {
            redirect.addFlashAttribute("error", "Demasiados intentos. Espera unos minutos.");
            return "redirect:/recovery/verify";
        }
        if (!(session.getAttribute(EMAIL) instanceof String email)) return "redirect:/recovery";
        try {
            AccountSecurityClient.RecoveryResponse result = access.verifyRecovery(email, code.trim());
            if (result != null && result.success()) {
                session.setAttribute(CODE, code.trim());
                return "redirect:/recovery/reset";
            }
        } catch (RestClientException | IllegalStateException ignored) {
            // Keep the public response generic and avoid disclosing account state.
        }
        redirect.addFlashAttribute("error", "El código no es válido o venció.");
        return "redirect:/recovery/verify";
    }

    @GetMapping("/recovery/reset")
    public String resetPage(HttpSession session, @RequestAttribute("_csrf") CsrfToken csrf, Model model) {
        if (!(session.getAttribute(EMAIL) instanceof String) || !(session.getAttribute(CODE) instanceof String)) {
            return "redirect:/recovery";
        }
        model.addAttribute("csrf", csrf);
        return "security/recovery-reset";
    }

    @PostMapping("/recovery/reset")
    public String reset(@RequestParam(name = "password", defaultValue = "") String password,
            @RequestParam(name = "confirmPassword", defaultValue = "") String confirmPassword,
            HttpServletRequest request, HttpSession session, RedirectAttributes redirect) {
        if (!allowed(request, "reset")) {
            redirect.addFlashAttribute("error", "Demasiados intentos. Espera unos minutos.");
            return "redirect:/recovery/reset";
        }
        if (!(session.getAttribute(EMAIL) instanceof String email)
                || !(session.getAttribute(CODE) instanceof String code)) return "redirect:/recovery";
        if (password.length() < 8 || password.length() > 128 || !password.equals(confirmPassword)) {
            redirect.addFlashAttribute("error", "Usa una contraseña de 8 a 128 caracteres y confirma que coincida.");
            return "redirect:/recovery/reset";
        }
        try {
            AccountSecurityClient.RecoveryResponse result = access.resetRecovery(email, code, password);
            if (result != null && result.success()) {
                session.removeAttribute(EMAIL);
                session.removeAttribute(CODE);
                redirect.addFlashAttribute("message", "Contraseña actualizada. Ya puedes iniciar sesión.");
                return "redirect:/";
            }
        } catch (RestClientException | IllegalStateException ignored) {
            // Keep the public response generic.
        }
        session.removeAttribute(EMAIL);
        session.removeAttribute(CODE);
        redirect.addFlashAttribute("error", "No se pudo restablecer la contraseña. Solicita un nuevo código.");
        return "redirect:/recovery";
    }

    private static boolean allowed(HttpServletRequest request, String action) {
        long now = Instant.now().getEpochSecond();
        String ip = request.getRemoteAddr() == null ? "unknown" : request.getRemoteAddr();
        String key = action + ":" + ip;
        Window updated = REQUESTS.compute(key, (ignored, window) -> {
            if (window == null || window.startedAt() + WINDOW_SECONDS <= now) return new Window(now, 1);
            return new Window(window.startedAt(), window.count() + 1);
        });
        if (REQUESTS.size() > 10_000) {
            REQUESTS.entrySet().removeIf(entry -> entry.getValue().startedAt() + WINDOW_SECONDS <= now);
        }
        return updated.count() <= LIMIT;
    }

    private record Window(long startedAt, int count) { }
}
