package com.Servicio.Acceso.web;

import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import com.Servicio.Acceso.security.JwtCookieService;
import com.Servicio.Acceso.service.LoginNotificationService;
import com.Servicio.Acceso.service.SecurityActivityService;
import com.Servicio.Acceso.service.TotpService;
import com.Servicio.Acceso.service.UserSessionService;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

@Controller
public class MfaChallengeController {

    private static final String PENDING_EMAIL = "pendingMfaEmail";
    private final TotpService totp;
    private final UserDetailsService users;
    private final UserSessionService sessions;
    private final JwtCookieService jwtCookie;
    private final LoginNotificationService notifications;
    private final SecurityActivityService activity;

    public MfaChallengeController(TotpService totp, UserDetailsService users, UserSessionService sessions,
            JwtCookieService jwtCookie, LoginNotificationService notifications, SecurityActivityService activity) {
        this.totp = totp;
        this.users = users;
        this.sessions = sessions;
        this.jwtCookie = jwtCookie;
        this.notifications = notifications;
        this.activity = activity;
    }

    @GetMapping("/mfa/challenge")
    public String page(HttpSession session, @RequestAttribute("_csrf") CsrfToken csrf, Model model) {
        if (!(session.getAttribute(PENDING_EMAIL) instanceof String)) return "redirect:/login";
        model.addAttribute("csrf", csrf);
        return "usuarios/auth/mfa-challenge";
    }

    @PostMapping("/mfa/verify")
    public String verify(@RequestParam(name = "code", defaultValue = "") String code,
            HttpServletRequest request, HttpServletResponse response, HttpSession session,
            RedirectAttributes redirect) {
        if (!(session.getAttribute(PENDING_EMAIL) instanceof String email)) return "redirect:/login";
        if (!totp.verifyLoginCode(email, code.trim())) {
            redirect.addFlashAttribute("error", "Código incorrecto o temporalmente bloqueado.");
            return "redirect:/mfa/challenge";
        }
        request.changeSessionId();
        session.removeAttribute(PENDING_EMAIL);
        var principal = users.loadUserByUsername(email);
        jwtCookie.addJwtCookie(response, sessions.createSessionToken(principal, request));
        notifications.notifyLogin(email);
        activity.record(email, "LOGIN_MFA", "Inicio de sesión confirmado con segundo factor.");
        return "redirect:/servicios";
    }
}
