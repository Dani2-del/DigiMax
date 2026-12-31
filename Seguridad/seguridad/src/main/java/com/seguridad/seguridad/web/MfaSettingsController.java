package com.seguridad.seguridad.web;

import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.client.RestClientException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import com.seguridad.seguridad.security.AuthenticatedIdentity;
import com.seguridad.seguridad.security.RemoteAccessAuthenticationFilter;
import com.seguridad.seguridad.service.AccountSecurityClient;
import com.seguridad.seguridad.service.QrCodeService;

import jakarta.servlet.http.HttpServletResponse;

@Controller
public class MfaSettingsController {

    private final AccountSecurityClient access;
    private final QrCodeService qrCodes;

    public MfaSettingsController(AccountSecurityClient access, QrCodeService qrCodes) {
        this.access = access;
        this.qrCodes = qrCodes;
    }

    @GetMapping("/mfa")
    public String page(@org.springframework.security.core.annotation.AuthenticationPrincipal AuthenticatedIdentity identity,
            @RequestAttribute(RemoteAccessAuthenticationFilter.TOKEN_ATTRIBUTE) String token,
            @RequestAttribute("_csrf") CsrfToken csrf, Model model) {
        boolean hasRecoveryEmail = false;
        String recoveryEmail = null;
        try {
            model.addAttribute("mfa", access.mfaStatus(token));
            AccountSecurityClient.RecoveryEmailOverview recoveryOverview = access.recoveryEmailOverview(token);
            if (recoveryOverview != null && recoveryOverview.recoveryEmail() != null
                    && !recoveryOverview.recoveryEmail().isBlank()) {
                hasRecoveryEmail = true;
                recoveryEmail = recoveryOverview.recoveryEmail();
            }
        } catch (RestClientException exception) {
            model.addAttribute("error", "No se pudo consultar la verificación en dos pasos.");
            model.addAttribute("mfa", new AccountSecurityClient.MfaStatus(false, 0));
        }
        model.addAttribute("hasRecoveryEmail", hasRecoveryEmail);
        model.addAttribute("recoveryEmail", recoveryEmail);
        model.addAttribute("identity", identity);
        model.addAttribute("csrf", csrf);
        return "security/mfa";
    }

    @GetMapping("/mfa/setup")
    public String setup(@org.springframework.security.core.annotation.AuthenticationPrincipal AuthenticatedIdentity identity,
            @RequestAttribute(RemoteAccessAuthenticationFilter.TOKEN_ATTRIBUTE) String token,
            @RequestAttribute("_csrf") CsrfToken csrf, Model model, RedirectAttributes redirect,
            HttpServletResponse response) {
        try {
            AccountSecurityClient.MfaStatus status = access.mfaStatus(token);
            if (status.enabled()) return "redirect:/mfa";
            if (!hasVerifiedRecoveryEmail(token)) {
                redirect.addFlashAttribute("error",
                        "Primero debes configurar y verificar un correo de recuperación para activar la verificación en dos pasos.");
                return "redirect:/mfa";
            }
            AccountSecurityClient.MfaSetup setup = access.startMfaSetup(token);
            model.addAttribute("setup", setup);
            model.addAttribute("qrDataUri", qrCodes.asPngDataUri(setup.otpauthUri()));
            model.addAttribute("identity", identity);
            model.addAttribute("csrf", csrf);
            response.setHeader("Cache-Control", "no-store, max-age=0");
            response.setHeader("Pragma", "no-cache");
            response.setHeader("Referrer-Policy", "no-referrer");
            return "security/mfa-setup";
        } catch (RestClientException | IllegalStateException exception) {
            redirect.addFlashAttribute("error", "No se pudo iniciar la configuración. Inténtalo más tarde.");
            return "redirect:/mfa";
        }
    }

    @PostMapping("/mfa/confirm")
    public String confirm(@RequestAttribute(RemoteAccessAuthenticationFilter.TOKEN_ATTRIBUTE) String token,
            @RequestParam(name = "code", defaultValue = "") String code, RedirectAttributes redirect) {
        try {
            if (!hasVerifiedRecoveryEmail(token)) {
                redirect.addFlashAttribute("error",
                        "Primero debes configurar y verificar un correo de recuperación para activar la verificación en dos pasos.");
                return "redirect:/mfa";
            }
            AccountSecurityClient.MfaConfirm result = access.confirmMfa(token, code.trim());
            if (result != null && result.enabled()) {
                redirect.addFlashAttribute("recoveryCodes", result.recoveryCodes());
                redirect.addFlashAttribute("message", "Verificación en dos pasos activada.");
            } else {
                redirect.addFlashAttribute("error", "El código no es válido. Inténtalo de nuevo.");
            }
        } catch (RestClientException | IllegalStateException exception) {
            redirect.addFlashAttribute("error", "No se pudo confirmar la configuración.");
        }
        return "redirect:/mfa";
    }

    @PostMapping("/mfa/disable")
    public String disable(@RequestAttribute(RemoteAccessAuthenticationFilter.TOKEN_ATTRIBUTE) String token,
            @RequestParam(name = "code", defaultValue = "") String code, RedirectAttributes redirect) {
        try {
            var result = access.disableMfa(token, code.trim());
            if (result != null && result.success()) redirect.addFlashAttribute("message", "Segundo factor desactivado.");
            else redirect.addFlashAttribute("error", "Código incorrecto. No se desactivó la protección.");
        } catch (RestClientException | IllegalStateException exception) {
            redirect.addFlashAttribute("error", "No se pudo actualizar esta protección.");
        }
        return "redirect:/mfa";
    }

    private boolean hasVerifiedRecoveryEmail(String token) {
        AccountSecurityClient.RecoveryEmailOverview overview = access.recoveryEmailOverview(token);
        return overview != null && overview.recoveryEmail() != null && !overview.recoveryEmail().isBlank();
    }
}
