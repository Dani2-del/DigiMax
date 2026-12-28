package com.seguridad.seguridad.web;

import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.client.RestClientException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import com.seguridad.seguridad.security.AuthenticatedIdentity;
import com.seguridad.seguridad.security.RemoteAccessAuthenticationFilter;
import com.seguridad.seguridad.service.AccountSecurityClient;
import com.seguridad.seguridad.service.AccountSecurityClient.RecoveryEmailAction;
import com.seguridad.seguridad.service.AccountSecurityClient.RecoveryEmailOverview;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;

@Controller
public class RecoveryEmailController {

    private static final Logger LOGGER = LoggerFactory.getLogger(RecoveryEmailController.class);
    private static final String PENDING_ID = "securityRecoveryEmailRequestId";
    private static final String PENDING_EMAIL = "securityRecoveryEmailAddress";
    private static final int REQUEST_LIMIT = 8;
    private static final long WINDOW_SECONDS = 900;
    private static final ConcurrentHashMap<String, Window> REQUESTS = new ConcurrentHashMap<>();

    private final AccountSecurityClient access;
    private final String accessUrl;

    public RecoveryEmailController(AccountSecurityClient access,
            @Value("${app.acceso.base-url}") String accessUrl) {
        this.access = access;
        this.accessUrl = accessUrl;
    }

    @ModelAttribute("accesoUrl")
    public String accessUrl() {
        return accessUrl;
    }

    @GetMapping("/account/recovery-email")
    public String settings(
            @AuthenticationPrincipal AuthenticatedIdentity identity,
            @RequestAttribute(RemoteAccessAuthenticationFilter.TOKEN_ATTRIBUTE) String token,
            @RequestAttribute("_csrf") CsrfToken csrf,
            Model model) {
        model.addAttribute("identity", identity);
        model.addAttribute("csrf", csrf);
        try {
            RecoveryEmailOverview overview = access.recoveryEmailOverview(token);
            model.addAttribute("overview", overview);
            model.addAttribute("overviewUnavailable", false);
        } catch (RestClientException | IllegalStateException exception) {
            LOGGER.warn("No se pudo cargar la configuración del correo de recuperación.", exception);
            model.addAttribute("overviewUnavailable", true);
        }
        return "security/account-recovery-email";
    }

    @PostMapping("/account/recovery-email/request")
    public String request(
            @RequestAttribute(RemoteAccessAuthenticationFilter.TOKEN_ATTRIBUTE) String token,
            @RequestParam(name = "email", defaultValue = "") String suppliedEmail,
            HttpServletRequest request,
            HttpSession session,
            RedirectAttributes redirect) {
        if (!allowed(request)) {
            redirect.addFlashAttribute("error", "Demasiadas solicitudes. Espera unos minutos e inténtalo otra vez.");
            return "redirect:/account/recovery-email";
        }
        String email = suppliedEmail.trim().toLowerCase(Locale.ROOT);
        if (!validEmail(email)) {
            redirect.addFlashAttribute("error", "Ingresa un correo válido.");
            return "redirect:/account/recovery-email";
        }
        try {
            RecoveryEmailAction result = access.requestRecoveryEmail(token, email);
            if (result == null) {
                redirect.addFlashAttribute("error", "No se pudo iniciar la solicitud.");
                return "redirect:/account/recovery-email";
            }
            if ("ALREADY_CONFIGURED".equals(result.status())) {
                redirect.addFlashAttribute("message", "Tu cuenta ya tiene un correo de recuperación verificado.");
                return "redirect:/account/recovery-email";
            }
            if ("INVALID_EMAIL".equals(result.status()) || "EMAIL_UNAVAILABLE".equals(result.status())) {
                redirect.addFlashAttribute("error", "No se puede usar esa dirección para recuperación.");
                return "redirect:/account/recovery-email";
            }
            if ("RATE_LIMITED".equals(result.status())) {
                redirect.addFlashAttribute("error", "Has solicitado varios códigos. Espera un momento antes de intentar otra vez.");
                return "redirect:/account/recovery-email";
            }

            session.setAttribute(PENDING_ID, result.requestId());
            session.setAttribute(PENDING_EMAIL, email);
            if ("PENDING_CONSENT".equals(result.status())) {
                redirect.addFlashAttribute("message",
                        "Enviamos una solicitud al correo indicado. Su titular debe iniciar sesión, revisar la solicitud e ingresar el código recibido para aprobarla.");
                return "redirect:/account/recovery-email";
            }
            if ("VERIFIED".equals(result.status())) {
                clearPending(session);
                redirect.addFlashAttribute("message", "El correo de recuperación quedó verificado.");
                return "redirect:/account/recovery-email";
            }
            return "redirect:/account/recovery-email/verify";
        } catch (RestClientException | IllegalStateException exception) {
            redirect.addFlashAttribute("error", "No se pudo procesar la solicitud. Inténtalo más tarde.");
            return "redirect:/account/recovery-email";
        }
    }

    @GetMapping("/account/recovery-email/verify")
    public String verifyPage(
            @AuthenticationPrincipal AuthenticatedIdentity identity,
            @RequestAttribute("_csrf") CsrfToken csrf,
            HttpSession session,
            Model model) {
        if (!(session.getAttribute(PENDING_ID) instanceof String)
                || !(session.getAttribute(PENDING_EMAIL) instanceof String email)) {
            return "redirect:/account/recovery-email";
        }
        model.addAttribute("identity", identity);
        model.addAttribute("csrf", csrf);
        model.addAttribute("recoveryEmail", email);
        return "security/verify-recovery-email";
    }

    @PostMapping("/account/recovery-email/verify")
    public String verify(
            @RequestAttribute(RemoteAccessAuthenticationFilter.TOKEN_ATTRIBUTE) String token,
            @RequestParam(name = "code", defaultValue = "") String code,
            HttpSession session,
            RedirectAttributes redirect) {
        if (!(session.getAttribute(PENDING_ID) instanceof String requestId)) {
            return "redirect:/account/recovery-email";
        }
        if (!code.matches("\\d{6}")) {
            redirect.addFlashAttribute("error", "Ingresa el código de seis dígitos.");
            return "redirect:/account/recovery-email/verify";
        }
        try {
            RecoveryEmailAction result = access.verifyRecoveryEmail(token, requestId, code);
            if (result != null && "VERIFIED".equals(result.status())) {
                clearPending(session);
                redirect.addFlashAttribute("message", "El correo de recuperación quedó verificado.");
                return "redirect:/account/recovery-email";
            }
            if (result != null && "PENDING_CONSENT".equals(result.status())) {
                clearPending(session);
                redirect.addFlashAttribute("message",
                        "El titular del correo debe iniciar sesión y aprobar la solicitud antes de vincularlo.");
                return "redirect:/account/recovery-email";
            }
            if (result != null && "EMAIL_UNAVAILABLE".equals(result.status())) {
                clearPending(session);
                redirect.addFlashAttribute("error", "No se puede usar esa dirección para recuperación.");
                return "redirect:/account/recovery-email";
            }
            String message = result == null ? "No se pudo verificar el código."
                    : switch (result.status()) {
                        case "CODE_EXPIRED", "EXPIRED" -> "El código o la solicitud venció. Inicia una nueva solicitud.";
                        case "LOCKED" -> "Se agotaron los intentos. Inicia una nueva solicitud.";
                        default -> "El código no es válido.";
                    };
            redirect.addFlashAttribute("error", message);
            if (result != null && ("CODE_EXPIRED".equals(result.status()) || "EXPIRED".equals(result.status())
                    || "LOCKED".equals(result.status()))) clearPending(session);
            return "redirect:/account/recovery-email/verify";
        } catch (RestClientException | IllegalStateException exception) {
            redirect.addFlashAttribute("error", "No se pudo verificar el código. Inténtalo nuevamente.");
            return "redirect:/account/recovery-email/verify";
        }
    }

    @PostMapping("/account/recovery-email/consent")
    public String decide(
            @RequestAttribute(RemoteAccessAuthenticationFilter.TOKEN_ATTRIBUTE) String token,
            @RequestParam("requestId") String requestId,
            @RequestParam("approved") boolean approved,
            @RequestParam(name = "code", defaultValue = "") String code,
            RedirectAttributes redirect) {
        if (!StringUtils.hasText(requestId) || (approved && !code.matches("\\d{6}"))) {
            redirect.addFlashAttribute("error", approved
                    ? "Ingresa el código de seis dígitos para aprobar." : "La solicitud no es válida.");
            return "redirect:/account/recovery-email";
        }
        try {
            RecoveryEmailAction result =
                    access.decideRecoveryEmailConsent(token, requestId, approved, code);
            if (result != null && "VERIFIED".equals(result.status())) {
                redirect.addFlashAttribute("message",
                        "Aprobaste la solicitud y el correo quedó vinculado como recuperación.");
            } else if (result != null && "REJECTED".equals(result.status())) {
                redirect.addFlashAttribute("message", "Rechazaste la solicitud.");
            } else if (result != null && "INVALID_CODE".equals(result.status())) {
                redirect.addFlashAttribute("error", "El código no es válido.");
            } else if (result != null && "CODE_EXPIRED".equals(result.status())) {
                redirect.addFlashAttribute("error", "El código venció. Pide que vuelvan a enviar la solicitud.");
            } else if (result != null && "LOCKED".equals(result.status())) {
                redirect.addFlashAttribute("error", "Se agotaron los intentos. Pide una nueva solicitud.");
            } else if (result != null && "EMAIL_UNAVAILABLE".equals(result.status())) {
                redirect.addFlashAttribute("error", "No se pudo vincular el correo porque ya está asociado.");
            } else {
                redirect.addFlashAttribute("error", "La solicitud venció o ya fue procesada.");
            }
        } catch (RestClientException | IllegalStateException exception) {
            redirect.addFlashAttribute("error", "No se pudo procesar la decisión. Inténtalo nuevamente.");
        }
        return "redirect:/account/recovery-email";
    }

    private static boolean allowed(HttpServletRequest request) {
        long now = System.currentTimeMillis() / 1000;
        String address = request.getRemoteAddr() == null ? "unknown" : request.getRemoteAddr();
        Window window = REQUESTS.compute(address, (ignored, current) -> {
            if (current == null || current.startedAt() + WINDOW_SECONDS <= now) return new Window(now, 1);
            return new Window(current.startedAt(), current.count() + 1);
        });
        if (REQUESTS.size() > 10_000) {
            REQUESTS.entrySet().removeIf(entry -> entry.getValue().startedAt() + WINDOW_SECONDS <= now);
        }
        return window.count() <= REQUEST_LIMIT;
    }

    private static boolean validEmail(String email) {
        return email.length() <= 254 && email.matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$");
    }

    private static void clearPending(HttpSession session) {
        session.removeAttribute(PENDING_ID);
        session.removeAttribute(PENDING_EMAIL);
    }

    private record Window(long startedAt, int count) { }
}
