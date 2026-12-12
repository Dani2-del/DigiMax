package com.seguridad.seguridad.web;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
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
import com.seguridad.seguridad.service.AccountSecurityMailClient;
import com.seguridad.seguridad.service.AccountSecurityClient.EmailChangeResponse;
import com.seguridad.seguridad.service.AccountSecurityClient.OperationResponse;
import com.seguridad.seguridad.service.AccountSecurityClient.StatusResponse;

import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

@Controller
public class AccountSettingsController {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int CODE_TTL_SECONDS = 600;
    private static final int MAX_ATTEMPTS = 5;
    private static final String PENDING_PASSWORD = "securityPendingPassword";
    private static final String PENDING_EMAIL = "securityPendingEmail";
    private static final String PASSWORD_RESEND_AFTER = "securityPasswordResendAfter";
    private static final String EMAIL_RESEND_AFTER = "securityEmailResendAfter";
    private static final long RESEND_COOLDOWN_SECONDS = 60;

    private final AccountSecurityClient access;
    private final AccountSecurityMailClient mail;
    private final BCryptPasswordEncoder passwordEncoder = new BCryptPasswordEncoder();
    private final String accessUrl;
    private final boolean secureCookie;

    public AccountSettingsController(AccountSecurityClient access, AccountSecurityMailClient mail,
            @Value("${app.acceso.base-url}") String accessUrl,
            @Value("${app.cookie.secure:false}") boolean secureCookie) {
        this.access = access;
        this.mail = mail;
        this.accessUrl = accessUrl;
        this.secureCookie = secureCookie;
    }

    @ModelAttribute("accesoUrl")
    public String accessUrl() {
        return accessUrl;
    }

    @GetMapping("/account/password")
    public String passwordPage(@AuthenticationPrincipal AuthenticatedIdentity identity,
            @RequestAttribute("_csrf") CsrfToken csrf, Model model,
            RedirectAttributes redirect) {
        if (!identity.hasPassword()) {
            redirect.addFlashAttribute("message",
                    "Esta cuenta no tiene una contraseÃ±a local para cambiar. Inicias sesiÃ³n con Google.");
            return "redirect:/";
        }
        model.addAttribute("identity", identity);
        model.addAttribute("csrf", csrf);
        return "security/account-password";
    }

    @PostMapping("/account/password/request")
    public String requestPasswordChange(
            @AuthenticationPrincipal AuthenticatedIdentity identity,
            @RequestAttribute(RemoteAccessAuthenticationFilter.TOKEN_ATTRIBUTE) String token,
            @RequestParam String currentPassword,
            @RequestParam String newPassword,
            @RequestParam String confirmPassword,
            HttpSession session,
            RedirectAttributes redirect) {
        if (!allowSend(session, PASSWORD_RESEND_AFTER)) {
            redirect.addFlashAttribute("error", "Espera un minuto antes de solicitar otro código.");
            return "redirect:/account/password";
        }
        if (!newPassword.equals(confirmPassword)) {
            redirect.addFlashAttribute("error", "Las contraseñas nuevas no coinciden.");
            return "redirect:/account/password";
        }
        try {
            StatusResponse validation = access.validatePassword(token, currentPassword, newPassword);
            if (validation == null || !"READY".equals(validation.status())) {
                redirect.addFlashAttribute("error", passwordValidationMessage(
                        validation == null ? "UNAVAILABLE" : validation.status()));
                return "redirect:/account/password";
            }

            String code = generateCode();
            PendingPassword pending = new PendingPassword(identity.email(),
                    passwordEncoder.encode(newPassword), hashCode(code), Instant.now().plusSeconds(CODE_TTL_SECONDS), 0);
            session.setAttribute(PENDING_PASSWORD, pending);
            mail.sendPasswordChangeCode(identity.email(), identity.name(), code);
            markSent(session, PASSWORD_RESEND_AFTER);
            return "redirect:/account/password/verify";
        } catch (RestClientException | IllegalStateException exception) {
            redirect.addFlashAttribute("error", "No se pudo iniciar el cambio. Inténtalo nuevamente más tarde.");
            return "redirect:/account/password";
        }
    }

    @GetMapping("/account/password/verify")
    public String verifyPasswordPage(@AuthenticationPrincipal AuthenticatedIdentity identity,
            @RequestAttribute("_csrf") CsrfToken csrf, HttpSession session, Model model) {
        PendingPassword pending = pendingPassword(session, identity);
        if (pending == null) {
            return "redirect:/account/password";
        }
        model.addAttribute("identity", identity);
        model.addAttribute("csrf", csrf);
        return "security/verify-password";
    }

    @PostMapping("/account/password/verify")
    public String confirmPasswordChange(
            @AuthenticationPrincipal AuthenticatedIdentity identity,
            @RequestAttribute(RemoteAccessAuthenticationFilter.TOKEN_ATTRIBUTE) String token,
            @RequestParam String code,
            HttpSession session,
            RedirectAttributes redirect) {
        PendingPassword pending = pendingPassword(session, identity);
        if (pending == null || !pending.expiresAt().isAfter(Instant.now())) {
            session.removeAttribute(PENDING_PASSWORD);
            redirect.addFlashAttribute("error", "El código venció. Solicita el cambio nuevamente.");
            return "redirect:/account/password";
        }
        if (!matchesCode(code, pending.codeHash())) {
            int attempts = pending.attempts() + 1;
            if (attempts >= MAX_ATTEMPTS) {
                session.removeAttribute(PENDING_PASSWORD);
                redirect.addFlashAttribute("error", "Se agotaron los intentos. Inicia el cambio nuevamente.");
                return "redirect:/account/password";
            }
            session.setAttribute(PENDING_PASSWORD, pending.withAttempts(attempts));
            redirect.addFlashAttribute("error", "El código no es correcto. Te quedan "
                    + (MAX_ATTEMPTS - attempts) + " intentos.");
            return "redirect:/account/password/verify";
        }

        try {
            OperationResponse result = access.changePassword(token, pending.passwordHash());
            if (result == null || !result.success()) {
                session.removeAttribute(PENDING_PASSWORD);
                redirect.addFlashAttribute("error", "No se pudo actualizar la contraseña. Inicia el cambio nuevamente.");
                return "redirect:/account/password";
            }
            session.removeAttribute(PENDING_PASSWORD);
            redirect.addFlashAttribute("message", "Contraseña actualizada. Cerramos las demás sesiones.");
            return "redirect:/";
        } catch (RestClientException | IllegalStateException exception) {
            redirect.addFlashAttribute("error", "No se pudo actualizar la contraseña. Inténtalo más tarde.");
            return "redirect:/account/password/verify";
        }
    }

    @PostMapping("/account/password/resend")
    public String resendPasswordCode(@AuthenticationPrincipal AuthenticatedIdentity identity,
            HttpSession session, RedirectAttributes redirect) {
        PendingPassword pending = pendingPassword(session, identity);
        if (pending == null) {
            redirect.addFlashAttribute("error", "Inicia nuevamente el cambio de contraseña.");
            return "redirect:/account/password";
        }
        if (!allowSend(session, PASSWORD_RESEND_AFTER)) {
            redirect.addFlashAttribute("error", "Espera un minuto antes de reenviar otro código.");
            return "redirect:/account/password/verify";
        }
        String code = generateCode();
        session.setAttribute(PENDING_PASSWORD, new PendingPassword(pending.currentEmail(),
                pending.passwordHash(), hashCode(code), Instant.now().plusSeconds(CODE_TTL_SECONDS), 0));
        try {
            mail.sendPasswordChangeCode(identity.email(), identity.name(), code);
            markSent(session, PASSWORD_RESEND_AFTER);
            redirect.addFlashAttribute("message", "Enviamos un nuevo código a tu correo actual.");
        } catch (RestClientException | IllegalStateException exception) {
            redirect.addFlashAttribute("error", "No se pudo reenviar el código. Inténtalo más tarde.");
        }
        return "redirect:/account/password/verify";
    }

    @GetMapping("/account/email")
    public String emailPage(@AuthenticationPrincipal AuthenticatedIdentity identity,
            @RequestAttribute("_csrf") CsrfToken csrf, Model model) {
        model.addAttribute("identity", identity);
        model.addAttribute("csrf", csrf);
        return "security/account-email";
    }

    @PostMapping("/account/email/request")
    public String requestEmailChange(
            @AuthenticationPrincipal AuthenticatedIdentity identity,
            @RequestAttribute(RemoteAccessAuthenticationFilter.TOKEN_ATTRIBUTE) String token,
            @RequestParam("newEmail") String newEmail,
            HttpSession session,
            RedirectAttributes redirect) {
        if (!allowSend(session, EMAIL_RESEND_AFTER)) {
            redirect.addFlashAttribute("error", "Espera un minuto antes de solicitar otros códigos.");
            return "redirect:/account/email";
        }
        String normalizedEmail = newEmail == null ? "" : newEmail.trim().toLowerCase(Locale.ROOT);
        if (normalizedEmail.equalsIgnoreCase(identity.email())) {
            redirect.addFlashAttribute("error", "Ese ya es el correo actual de tu cuenta.");
            return "redirect:/account/email";
        }
        try {
            StatusResponse availability = access.checkEmailAvailability(token, normalizedEmail);
            if (availability == null || !"READY".equals(availability.status())) {
                redirect.addFlashAttribute("error", emailValidationMessage(
                        availability == null ? "UNAVAILABLE" : availability.status()));
                return "redirect:/account/email";
            }
            String currentCode = generateCode();
            String newEmailCode = generateCode();
            PendingEmail pending = new PendingEmail(identity.email(), normalizedEmail,
                    hashCode(currentCode), hashCode(newEmailCode),
                    Instant.now().plusSeconds(CODE_TTL_SECONDS), 0, false, false);
            session.setAttribute(PENDING_EMAIL, pending);
            mail.sendCurrentEmailChangeCode(identity.email(), identity.name(), normalizedEmail, currentCode);
            mail.sendNewEmailVerificationCode(normalizedEmail, identity.name(), newEmailCode);
            markSent(session, EMAIL_RESEND_AFTER);
            return "redirect:/account/email/verify";
        } catch (RestClientException | IllegalStateException exception) {
            redirect.addFlashAttribute("error", "No se pudo iniciar el cambio. Intentalo nuevamente mas tarde.");
            return "redirect:/account/email";
        }
    }
    @GetMapping("/account/email/verify")
    public String verifyEmailPage(@AuthenticationPrincipal AuthenticatedIdentity identity,
            @RequestAttribute("_csrf") CsrfToken csrf, HttpSession session, Model model) {
        PendingEmail pending = pendingEmail(session, identity);
        if (pending == null) {
            return "redirect:/account/email";
        }
        model.addAttribute("identity", identity);
        model.addAttribute("csrf", csrf);
        model.addAttribute("pendingEmail", pending.newEmail());
        model.addAttribute("currentEmailVerified", pending.currentEmailVerified());
        model.addAttribute("newEmailVerified", pending.newEmailVerified());
        return "security/verify-email";
    }
    @PostMapping("/account/email/verify")
    public String confirmEmailChange(
            @AuthenticationPrincipal AuthenticatedIdentity identity,
            @RequestAttribute(RemoteAccessAuthenticationFilter.TOKEN_ATTRIBUTE) String token,
            @RequestParam(name = "currentEmailCode", defaultValue = "") String currentEmailCode,
            @RequestParam(name = "newEmailCode", defaultValue = "") String newEmailCode,
            HttpSession session,
            HttpServletResponse response,
            RedirectAttributes redirect) {
        PendingEmail pending = pendingEmail(session, identity);
        if (pending == null || !pending.expiresAt().isAfter(Instant.now())) {
            session.removeAttribute(PENDING_EMAIL);
            redirect.addFlashAttribute("error", "Los codigos vencieron. Solicita el cambio nuevamente.");
            return "redirect:/account/email";
        }
        boolean suppliedCurrent = StringUtils.hasText(currentEmailCode);
        boolean suppliedNew = StringUtils.hasText(newEmailCode);
        if (!suppliedCurrent && !suppliedNew) {
            redirect.addFlashAttribute("error", "Ingresa al menos uno de los codigos enviados.");
            return "redirect:/account/email/verify";
        }
        boolean currentVerified = pending.currentEmailVerified()
                || (suppliedCurrent && matchesCode(currentEmailCode, pending.currentCodeHash()));
        boolean newVerified = pending.newEmailVerified()
                || (suppliedNew && matchesCode(newEmailCode, pending.newEmailCodeHash()));
        boolean invalid = (suppliedCurrent && !pending.currentEmailVerified() && !currentVerified)
                || (suppliedNew && !pending.newEmailVerified() && !newVerified);
        if (invalid) {
            int attempts = pending.attempts() + 1;
            if (attempts >= MAX_ATTEMPTS) {
                session.removeAttribute(PENDING_EMAIL);
                redirect.addFlashAttribute("error", "Se agotaron los intentos. Inicia el cambio nuevamente.");
                return "redirect:/account/email";
            }
            session.setAttribute(PENDING_EMAIL,
                    pending.withVerification(currentVerified, newVerified, attempts));
            redirect.addFlashAttribute("error", "Uno de los codigos no es correcto. Te quedan "
                    + (MAX_ATTEMPTS - attempts) + " intentos.");
            return "redirect:/account/email/verify";
        }
        if (!currentVerified || !newVerified) {
            session.setAttribute(PENDING_EMAIL,
                    pending.withVerification(currentVerified, newVerified, pending.attempts()));
            redirect.addFlashAttribute("message", "Un correo confirmado. Falta verificar el otro.");
            return "redirect:/account/email/verify";
        }

        try {
            EmailChangeResponse result = access.changeEmail(token, pending.newEmail());
            if (result == null || !StringUtils.hasText(result.token())) {
                redirect.addFlashAttribute("error", "No se pudo actualizar el correo. Inicia el cambio nuevamente.");
                return "redirect:/account/email";
            }
            session.removeAttribute(PENDING_EMAIL);
            long remainingSeconds = Math.max(0, result.expiresAtEpochSeconds() - Instant.now().getEpochSecond());
            ResponseCookie cookie = ResponseCookie.from("JWT_TOKEN", result.token())
                    .path("/").httpOnly(true).secure(secureCookie).sameSite("Lax")
                    .maxAge(Duration.ofSeconds(remainingSeconds)).build();
            response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
            redirect.addFlashAttribute("message", "Correo actualizado. Se cerraron las demas sesiones.");
            return "redirect:/";
        } catch (RestClientException | IllegalStateException exception) {
            redirect.addFlashAttribute("error", "No se pudo actualizar el correo. Intentalo mas tarde.");
            return "redirect:/account/email/verify";
        }
    }
    @PostMapping("/account/email/resend")
    public String resendEmailCode(@AuthenticationPrincipal AuthenticatedIdentity identity,
            @RequestAttribute(RemoteAccessAuthenticationFilter.TOKEN_ATTRIBUTE) String token,
            HttpSession session, RedirectAttributes redirect) {
        if (!allowSend(session, EMAIL_RESEND_AFTER)) {
            redirect.addFlashAttribute("error", "Espera un minuto antes de reenviar otros códigos.");
            return "redirect:/account/email/verify";
        }
        PendingEmail pending = pendingEmail(session, identity);
        if (pending == null) {
            redirect.addFlashAttribute("error", "Inicia nuevamente el cambio de correo.");
            return "redirect:/account/email";
        }
        try {
            StatusResponse availability = access.checkEmailAvailability(token, pending.newEmail());
            if (availability == null || !"READY".equals(availability.status())) {
                session.removeAttribute(PENDING_EMAIL);
                redirect.addFlashAttribute("error", emailValidationMessage(
                        availability == null ? "UNAVAILABLE" : availability.status()));
                return "redirect:/account/email";
            }
            String currentCode = generateCode();
            String newEmailCode = generateCode();
            session.setAttribute(PENDING_EMAIL, new PendingEmail(pending.currentEmail(), pending.newEmail(),
                    hashCode(currentCode), hashCode(newEmailCode),
                    Instant.now().plusSeconds(CODE_TTL_SECONDS), 0, false, false));
            mail.sendCurrentEmailChangeCode(identity.email(), identity.name(), pending.newEmail(), currentCode);
            mail.sendNewEmailVerificationCode(pending.newEmail(), identity.name(), newEmailCode);
            markSent(session, EMAIL_RESEND_AFTER);
            redirect.addFlashAttribute("message", "Enviamos codigos nuevos a ambos correos.");
        } catch (RestClientException | IllegalStateException exception) {
            redirect.addFlashAttribute("error", "No se pudieron reenviar los codigos. Intentalo mas tarde.");
        }
        return "redirect:/account/email/verify";
    }
    private static PendingPassword pendingPassword(HttpSession session, AuthenticatedIdentity identity) {
        Object value = session.getAttribute(PENDING_PASSWORD);
        if (value instanceof PendingPassword pending && pending.currentEmail().equalsIgnoreCase(identity.email())) {
            return pending;
        }
        return null;
    }

    private static PendingEmail pendingEmail(HttpSession session, AuthenticatedIdentity identity) {
        Object value = session.getAttribute(PENDING_EMAIL);
        if (value instanceof PendingEmail pending && pending.currentEmail().equalsIgnoreCase(identity.email())) {
            return pending;
        }
        return null;
    }

    private static String generateCode() {
        return String.format(Locale.ROOT, "%06d", RANDOM.nextInt(1_000_000));
    }

    private static boolean allowSend(HttpSession session, String key) {
        Object value = session.getAttribute(key);
        return !(value instanceof Long retryAfter) || Instant.now().getEpochSecond() >= retryAfter;
    }

    private static void markSent(HttpSession session, String key) {
        session.setAttribute(key, Instant.now().getEpochSecond() + RESEND_COOLDOWN_SECONDS);
    }

    private static String hashCode(String code) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(code.getBytes(StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(digest);
        } catch (java.security.NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 no está disponible.", exception);
        }
    }

    private static boolean matchesCode(String code, String expectedHash) {
        if (!StringUtils.hasText(code) || code.length() != 6 || expectedHash == null) {
            return false;
        }
        return MessageDigest.isEqual(hashCode(code.trim()).getBytes(StandardCharsets.US_ASCII),
                expectedHash.getBytes(StandardCharsets.US_ASCII));
    }

    private static String passwordValidationMessage(String status) {
        return switch (status) {
            case "INVALID_CURRENT_PASSWORD" -> "La contraseña actual no es correcta.";
            case "INVALID_NEW_PASSWORD" -> "La nueva contraseña debe tener al menos 8 caracteres y ser distinta.";
            default -> "No se pudo validar la solicitud. Inténtalo más tarde.";
        };
    }

    private static String emailValidationMessage(String status) {
        return switch (status) {
            case "INVALID_INPUT" -> "Ingresa un correo válido.";
            case "EMAIL_IN_USE" -> "Ese correo ya está asociado a otra cuenta.";
            case "ACCOUNT_NOT_FOUND" -> "No encontramos tu cuenta.";
            default -> "No se pudo validar el correo. Inténtalo más tarde.";
        };
    }

    private record PendingPassword(String currentEmail, String passwordHash, String codeHash,
            Instant expiresAt, int attempts) {
        PendingPassword withAttempts(int value) {
            return new PendingPassword(currentEmail, passwordHash, codeHash, expiresAt, value);
        }
    }

    private record PendingEmail(String currentEmail, String newEmail, String currentCodeHash,
            String newEmailCodeHash, Instant expiresAt, int attempts,
            boolean currentEmailVerified, boolean newEmailVerified) {
        PendingEmail withVerification(boolean currentVerified, boolean newVerified, int value) {
            return new PendingEmail(currentEmail, newEmail, currentCodeHash, newEmailCodeHash,
                    expiresAt, value, currentVerified, newVerified);
        }
    }
}
