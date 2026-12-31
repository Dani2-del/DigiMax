package com.Servicio.Acceso.web;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import javax.imageio.ImageIO;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import org.springframework.web.client.RestClientException;
import org.springframework.beans.factory.annotation.Value;

import com.Servicio.Acceso.model.RecoveryEmailClaim;
import com.Servicio.Acceso.model.Usuario;
import com.Servicio.Acceso.repository.RecoveryEmailClaimRepository;
import com.Servicio.Acceso.repository.UsuarioRepository;
import com.Servicio.Acceso.security.JwtService;
import com.Servicio.Acceso.service.AccountService;
import com.Servicio.Acceso.service.MailDeliveryException;
import com.Servicio.Acceso.service.EmailService;
import com.Servicio.Acceso.service.TransportSitmClient;
import com.Servicio.Acceso.service.TransportSitmClient.SitmInfo;

import jakarta.servlet.http.HttpSession;

@Controller
public class AccountProfileController {

    private static final Logger LOGGER = LoggerFactory.getLogger(AccountProfileController.class);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final long CODE_LIFETIME_MILLIS = 10 * 60 * 1000;
    private static final int MAX_CODE_ATTEMPTS = 5;
    private static final String PENDING_PROFILE_CHANGE = "pendingProfileChange";
    private static final Set<String> TRANSPORT_SITMS = Set.of(
            "TRANSCARIBE", "TRANSMILENIO", "TRANSMETRO");

    private final AccountService accountService;
    private final UsuarioRepository usuarios;
    private final RecoveryEmailClaimRepository recoveryEmailClaims;
    private final EmailService emailService;
    private final JwtService jwtService;
    private final TransportSitmClient transportSitmClient;
    private final String seguridadUrl;
    private final String comunicacionesUrl;

    public AccountProfileController(AccountService accountService, UsuarioRepository usuarios,
            RecoveryEmailClaimRepository recoveryEmailClaims,
            EmailService emailService, JwtService jwtService,
            TransportSitmClient transportSitmClient,
            @Value("${app.services.seguridad-url:http://localhost:8088}") String seguridadUrl,
            @Value("${app.services.comunicaciones-url:http://localhost:8089}") String comunicacionesUrl) {
        this.accountService = accountService;
        this.usuarios = usuarios;
        this.recoveryEmailClaims = recoveryEmailClaims;
        this.emailService = emailService;
        this.jwtService = jwtService;
        this.transportSitmClient = transportSitmClient;
        this.seguridadUrl = seguridadUrl;
        this.comunicacionesUrl = comunicacionesUrl;
    }

    @GetMapping("/cuenta/perfil")
    public String perfil(@AuthenticationPrincipal UserDetails principal, Model model) {
        Usuario usuario = usuarios.findByCorreoIgnoreCase(principal.getUsername()).orElseThrow();
        addProfileBasics(usuario, model);
        try {
            SitmInfo sitmInfo = transportSitmClient.getSitm(jwtService.generateToken(principal));
            model.addAttribute("sitmActual", sitmInfo.currentSitm());
            model.addAttribute("sitmActualNombre", visibleSitm(sitmInfo.currentSitm()));
            model.addAttribute("sitmDisponible", true);
        } catch (RestClientException | IllegalStateException exception) {
            LOGGER.warn("No se pudo consultar el SITM del usuario {} en Transporte.", usuario.getId(), exception);
            model.addAttribute("sitmDisponible", false);
            model.addAttribute("sitmError",
                    "No se pudo consultar tu SITM ahora. Inténtalo nuevamente más tarde.");
        }
        return "cuenta-perfil";
    }

    private void addProfileBasics(Usuario usuario, Model model) {
        model.addAttribute("nombre", usuario.getNombre());
        model.addAttribute("iniciales", initials(usuario.getNombre()));
        model.addAttribute("avatarData", usuario.getAvatarData());
        model.addAttribute("correo", usuario.getCorreo());
        model.addAttribute("telefono", usuario.getTelefono() == null ? "" : usuario.getTelefono());
        model.addAttribute("notificacionesCorreo", usuario.isNotificacionesCorreo());
        model.addAttribute("usuarioVerificado", usuario.isVerificado());
        model.addAttribute("mfaEnabled", usuario.isMfaEnabled());
        model.addAttribute("googleLinked", usuario.isGoogleLinked());
        model.addAttribute("correoRecuperacion", recoveryEmailClaims.findByUsuarioId(usuario.getId())
                .map(RecoveryEmailClaim::getEmail).orElse(null));
        model.addAttribute("fechaRegistroTexto", usuario.getFechaRegistro() == null
                ? "No registrada"
                : usuario.getFechaRegistro().format(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")));
        model.addAttribute("rolVisible", visibleRole(usuario.getRole()));
        model.addAttribute("seguridadUrl", seguridadUrl);
        model.addAttribute("comunicacionesUrl", comunicacionesUrl);
        model.addAttribute("sitmDisponible", false);
        model.addAttribute("sitms", List.of(
                new SitmOption("TRANSCARIBE", "Transcaribe"),
                new SitmOption("TRANSMILENIO", "TransMilenio"),
                new SitmOption("TRANSMETRO", "Transmetro")));
        model.addAttribute("puedeCambiarSitm", Usuario.ROLE_USER.equals(usuario.getRole())
                || Usuario.ROLE_ADMIN.equals(usuario.getRole())
                || Usuario.ROLE_MODERATOR.equals(usuario.getRole()));
        model.addAttribute("esModeradorTransporte", esModeradorTransporte(usuario));
    }

    @PostMapping("/cuenta/perfil/avatar")
    public String actualizarAvatar(@AuthenticationPrincipal UserDetails principal,
            @RequestParam(name = "accion", defaultValue = "guardar") String accion,
            @RequestParam(name = "avatar", required = false) MultipartFile avatar,
            RedirectAttributes redirectAttributes) {
        Usuario usuario = usuarios.findByCorreoIgnoreCase(principal.getUsername()).orElseThrow();
        if ("eliminar".equalsIgnoreCase(accion)) {
            usuario.setAvatarData(null);
            usuarios.save(usuario);
            redirectAttributes.addFlashAttribute("message", "Se quitó tu foto de perfil.");
            return "redirect:/cuenta/perfil";
        }
        try {
            String encoded = encodeAvatar(avatar);
            if (encoded == null) {
                redirectAttributes.addFlashAttribute("error", "Selecciona una imagen PNG o JPG para tu foto de perfil.");
                return "redirect:/cuenta/perfil";
            }
            usuario.setAvatarData(encoded);
            usuarios.save(usuario);
            redirectAttributes.addFlashAttribute("message", "Tu foto de perfil quedó actualizada.");
        } catch (IllegalArgumentException exception) {
            redirectAttributes.addFlashAttribute("error", exception.getMessage());
        }
        return "redirect:/cuenta/perfil";
    }

    @PostMapping("/cuenta/perfil/preferencias")
    public String actualizarPreferencias(@AuthenticationPrincipal UserDetails principal,
            @RequestParam(name = "telefono", required = false, defaultValue = "") String telefono,
            @RequestParam(name = "notificacionesCorreo", defaultValue = "false") boolean notificacionesCorreo,
            RedirectAttributes redirectAttributes) {
        String cleanPhone = telefono == null ? "" : telefono.trim();
        if (StringUtils.hasText(cleanPhone) && !cleanPhone.matches("^[0-9+\\-\\s()]{7,20}$")) {
            redirectAttributes.addFlashAttribute("error", "Ingresa un número de teléfono válido (7 a 20 caracteres).");
            return "redirect:/cuenta/perfil";
        }
        Usuario usuario = usuarios.findByCorreoIgnoreCase(principal.getUsername()).orElseThrow();
        usuario.setTelefono(StringUtils.hasText(cleanPhone) ? cleanPhone : null);
        usuario.setNotificacionesCorreo(notificacionesCorreo);
        usuarios.save(usuario);
        redirectAttributes.addFlashAttribute("message", "Tus preferencias de contacto y notificaciones quedaron guardadas.");
        return "redirect:/cuenta/perfil";
    }

    private static String encodeAvatar(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            return null;
        }
        if (file.getSize() > 2 * 1024 * 1024) {
            throw new IllegalArgumentException("La foto de perfil no puede superar 2 MB.");
        }
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException exception) {
            throw new IllegalArgumentException("No se pudo leer la imagen seleccionada.");
        }
        String contentType = detectImageContentType(bytes);
        if (contentType == null) {
            throw new IllegalArgumentException("Solo se permiten imágenes PNG o JPG para la foto de perfil.");
        }
        try {
            BufferedImage decoded = ImageIO.read(new ByteArrayInputStream(bytes));
            if (decoded == null || decoded.getWidth() < 1 || decoded.getHeight() < 1
                    || decoded.getWidth() > 5000 || decoded.getHeight() > 5000
                    || (long) decoded.getWidth() * decoded.getHeight() > 12_000_000L) {
                throw new IllegalArgumentException("La imagen seleccionada no es válida.");
            }
        } catch (IOException exception) {
            throw new IllegalArgumentException("No se pudo procesar la imagen seleccionada.");
        }
        return "data:" + contentType + ";base64," + Base64.getEncoder().encodeToString(bytes);
    }

    private static String detectImageContentType(byte[] bytes) {
        if (bytes.length >= 8
                && (bytes[0] & 0xFF) == 0x89 && bytes[1] == 0x50 && bytes[2] == 0x4E && bytes[3] == 0x47
                && bytes[4] == 0x0D && bytes[5] == 0x0A && bytes[6] == 0x1A && bytes[7] == 0x0A) {
            return "image/png";
        }
        if (bytes.length >= 3
                && (bytes[0] & 0xFF) == 0xFF && (bytes[1] & 0xFF) == 0xD8 && (bytes[2] & 0xFF) == 0xFF) {
            return "image/jpeg";
        }
        return null;
    }

    private static String initials(String nombre) {
        if (!StringUtils.hasText(nombre)) {
            return "D";
        }
        String[] parts = nombre.trim().split("\\s+");
        if (parts.length == 1) {
            return parts[0].substring(0, 1).toUpperCase(Locale.ROOT);
        }
        return (parts[0].substring(0, 1) + parts[1].substring(0, 1)).toUpperCase(Locale.ROOT);
    }

    private static String visibleRole(String role) {
        if (Usuario.ROLE_ADMIN.equals(role)) return "Administrador";
        if (Usuario.ROLE_MODERATOR.equals(role)) return "Moderador";
        if (Usuario.ROLE_CONDUCTOR.equals(role)) return "Conductor";
        return "Usuario";
    }

    @PostMapping("/cuenta/perfil/sitm")
    public String cambiarSitm(@AuthenticationPrincipal UserDetails principal,
            @RequestParam String sitm,
            RedirectAttributes redirectAttributes) {
        String requestedSitm = sitm == null ? "" : sitm.trim().toUpperCase(Locale.ROOT);
        if (!TRANSPORT_SITMS.contains(requestedSitm)) {
            redirectAttributes.addFlashAttribute("error", "Selecciona un sistema de transporte válido.");
            return "redirect:/cuenta/perfil";
        }

        Usuario usuario = usuarios.findByCorreoIgnoreCase(principal.getUsername()).orElseThrow();
        String accessToken = jwtService.generateToken(principal);
        boolean transportModerator = esModeradorTransporte(usuario);
        try {
            SitmInfo current = transportSitmClient.getSitm(accessToken);
            if (requestedSitm.equals(current.currentSitm())) {
                redirectAttributes.addFlashAttribute("mensaje", "Ya tienes seleccionado ese SITM.");
                return "redirect:/cuenta/perfil";
            }
            if (transportModerator) {
                emailService.enviarAvisoCambioSitmModerador(
                        usuario.getCorreo(), usuario.getNombre(),
                        visibleSitm(current.currentSitm()), visibleSitm(requestedSitm));
                redirectAttributes.addFlashAttribute("mensaje",
                        "No cambiamos tu SITM porque eres moderador. Te enviamos un correo con la explicación "
                                + "y los pasos para contactar a soporte.");
                return "redirect:/cuenta/perfil";
            }
            transportSitmClient.changeSitm(accessToken, requestedSitm);
            redirectAttributes.addFlashAttribute("mensaje", "Tu SITM se actualizó correctamente.");
        } catch (RestClientException | IllegalStateException exception) {
            LOGGER.warn("No se pudo actualizar el SITM del usuario {}.", usuario.getId(), exception);
            redirectAttributes.addFlashAttribute("error",
                    "No se pudo actualizar tu SITM. Inténtalo nuevamente más tarde.");
        } catch (MailDeliveryException exception) {
            LOGGER.error("No se pudo enviar el aviso de cambio de SITM al moderador {}.",
                    usuario.getId(), exception);
            redirectAttributes.addFlashAttribute("error",
                    "No pudimos enviar el correo de aviso; tu SITM no cambió. Inténtalo más tarde.");
        }
        return "redirect:/cuenta/perfil";
    }

    private static String visibleSitm(String sitm) {
        return switch (sitm == null ? "" : sitm) {
            case "TRANSCARIBE" -> "Transcaribe";
            case "TRANSMILENIO" -> "TransMilenio";
            case "TRANSMETRO" -> "Transmetro";
            default -> "sin asignar";
        };
    }

    private static boolean esModeradorTransporte(Usuario usuario) {
        return Usuario.ROLE_MODERATOR.equals(usuario.getRole())
                && usuario.getServicioAsignado() != null
                && TRANSPORT_SITMS.contains(usuario.getServicioAsignado().toUpperCase(Locale.ROOT));
    }

    public record SitmOption(String code, String name) {
    }

    @PostMapping("/cuenta/perfil")
    public String solicitarCambio(@AuthenticationPrincipal UserDetails principal,
            @RequestParam String nombre,
            @RequestParam String correo,
            HttpSession session,
            Model model) {
        if (correo == null || !principal.getUsername().equalsIgnoreCase(correo.trim())) {
            return "redirect:" + seguridadUrl + "/account/email";
        }
        AccountService.ProfileUpdateResult result =
                accountService.validateNameUpdate(principal.getUsername(), nombre);
        if (result != AccountService.ProfileUpdateResult.READY) {
            addProfileBasics(usuarios.findByCorreoIgnoreCase(principal.getUsername()).orElseThrow(), model);
            model.addAttribute("nombre", nombre);
            model.addAttribute("error", profileError(result));
            return "cuenta-perfil";
        }

        Usuario usuario = usuarios.findByCorreoIgnoreCase(principal.getUsername()).orElseThrow();
        String code = generateCode();
        try {
            emailService.enviarCodigoCambioPerfil(
                    usuario.getCorreo(), usuario.getNombre(), code);
        } catch (MailDeliveryException exception) {
            addProfileBasics(usuario, model);
            model.addAttribute("nombre", nombre);
            model.addAttribute("error", "No se pudo enviar el código al correo actual. Inténtalo nuevamente.");
            return "cuenta-perfil";
        }

        session.setAttribute(PENDING_PROFILE_CHANGE, new PendingProfileChange(
                usuario.getCorreo(), nombre.trim(), usuario.getCorreo(),
                code, Instant.now().toEpochMilli() + CODE_LIFETIME_MILLIS, 0));
        return "redirect:/cuenta/perfil/verificar";
    }

    @GetMapping("/cuenta/perfil/verificar")
    public String mostrarVerificacion(HttpSession session, Model model) {
        PendingProfileChange pending = pendingChange(session);
        if (pending == null || Instant.now().toEpochMilli() >= pending.expiresAt()) {
            session.removeAttribute(PENDING_PROFILE_CHANGE);
            return "redirect:/cuenta/perfil";
        }
        model.addAttribute("correoVerificacion", pending.currentEmail());
        return "cuenta-verificar-perfil";
    }

    @PostMapping("/cuenta/perfil/verificar")
    public String confirmarCambio(@AuthenticationPrincipal UserDetails principal,
            @RequestParam String codigo,
            HttpSession session,
            RedirectAttributes redirectAttributes) {
        PendingProfileChange pending = pendingChange(session);
        if (pending == null || !pending.currentEmail().equalsIgnoreCase(principal.getUsername())
                || Instant.now().toEpochMilli() >= pending.expiresAt()) {
            session.removeAttribute(PENDING_PROFILE_CHANGE);
            redirectAttributes.addFlashAttribute("error", "El código venció. Solicita los cambios nuevamente.");
            return "redirect:/cuenta/perfil";
        }
        if (!MessageDigest.isEqual(pending.code().getBytes(StandardCharsets.UTF_8),
                (codigo == null ? "" : codigo.trim()).getBytes(StandardCharsets.UTF_8))) {
            int attempts = pending.attempts() + 1;
            if (attempts >= MAX_CODE_ATTEMPTS) {
                session.removeAttribute(PENDING_PROFILE_CHANGE);
                redirectAttributes.addFlashAttribute("error", "Se agotaron los intentos. Solicita los cambios de nuevo.");
            } else {
                session.setAttribute(PENDING_PROFILE_CHANGE, pending.withAttempts(attempts));
                redirectAttributes.addFlashAttribute("error",
                        "El código no es correcto. Te quedan " + (MAX_CODE_ATTEMPTS - attempts) + " intentos.");
            }
            return "redirect:/cuenta/perfil/verificar";
        }
        boolean updated = accountService.updateName(pending.currentEmail(), pending.name());
        if (!updated) {
            session.removeAttribute(PENDING_PROFILE_CHANGE);
            redirectAttributes.addFlashAttribute("error",
                    "No se pudieron guardar los cambios. Verifica que el correo siga disponible.");
            return "redirect:/cuenta/perfil";
        }

        session.removeAttribute(PENDING_PROFILE_CHANGE);
        redirectAttributes.addFlashAttribute("mensaje", "Tu nombre se actualizó correctamente.");
        return "redirect:/cuenta/perfil";
    }

    @PostMapping("/cuenta/perfil/reenviar")
    public String reenviarCodigo(@AuthenticationPrincipal UserDetails principal,
            HttpSession session,
            RedirectAttributes redirectAttributes) {
        PendingProfileChange pending = pendingChange(session);
        if (pending == null || !pending.currentEmail().equalsIgnoreCase(principal.getUsername())
                || Instant.now().toEpochMilli() >= pending.expiresAt()) {
            session.removeAttribute(PENDING_PROFILE_CHANGE);
            redirectAttributes.addFlashAttribute("error", "Solicita los cambios nuevamente para recibir un código.");
            return "redirect:/cuenta/perfil";
        }
        Usuario usuario = usuarios.findByCorreoIgnoreCase(principal.getUsername()).orElseThrow();
        String code = generateCode();
        try {
            emailService.enviarCodigoCambioPerfil(usuario.getCorreo(), usuario.getNombre(), code);
        } catch (MailDeliveryException exception) {
            redirectAttributes.addFlashAttribute("error", "No se pudo reenviar el código. Inténtalo más tarde.");
            return "redirect:/cuenta/perfil/verificar";
        }
        session.setAttribute(PENDING_PROFILE_CHANGE, new PendingProfileChange(
                pending.currentEmail(), pending.name(), pending.newEmail(), code,
                Instant.now().toEpochMilli() + CODE_LIFETIME_MILLIS, 0));
        redirectAttributes.addFlashAttribute("mensaje", "Enviamos un nuevo código a tu correo actual.");
        return "redirect:/cuenta/perfil/verificar";
    }

    private PendingProfileChange pendingChange(HttpSession session) {
        Object pending = session.getAttribute(PENDING_PROFILE_CHANGE);
        return pending instanceof PendingProfileChange change ? change : null;
    }

    private String generateCode() {
        return String.format(Locale.ROOT, "%06d", RANDOM.nextInt(1_000_000));
    }

    private String profileError(AccountService.ProfileUpdateResult result) {
        return switch (result) {
            case INVALID_INPUT -> "Ingresa un nombre válido.";
            case EMAIL_IN_USE -> "Ese correo ya está asociado a otra cuenta.";
            case ACCOUNT_NOT_FOUND -> "No encontramos tu cuenta.";
            case READY -> "";
        };
    }

    private record PendingProfileChange(String currentEmail, String name, String newEmail,
            String code, long expiresAt, int attempts) {

        PendingProfileChange withAttempts(int newAttempts) {
            return new PendingProfileChange(currentEmail, name, newEmail, code, expiresAt, newAttempts);
        }
    }
}
