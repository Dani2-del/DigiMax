package com.Servicio.Billetera.web;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Base64;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import jakarta.servlet.http.HttpServletRequest;

import com.Servicio.Billetera.security.AuthenticatedIdentity;
import com.Servicio.Billetera.security.RemoteAccessAuthenticationFilter;
import com.Servicio.Billetera.service.CommunicationsClient;
import com.Servicio.Billetera.service.WalletTransactionReportsClient;
import com.Servicio.Billetera.service.WalletTransactionReportsClient.UserReport;

@Controller
@RequestMapping("/admin/reportes-usuarios")
public class AdminUserReportsController {

    private static final Logger LOGGER = LoggerFactory.getLogger(AdminUserReportsController.class);
    private static final int PAGE_SIZE = 10;
    private static final int MAX_IMAGE_BYTES = 2 * 1024 * 1024;
    private static final String SERVICE_CODE = "BILLETERA";

    private final WalletTransactionReportsClient reportsClient;
    private final CommunicationsClient communicationsClient;
    private final String accesoUrl;

    public AdminUserReportsController(
            WalletTransactionReportsClient reportsClient,
            CommunicationsClient communicationsClient,
            @Value("${app.acceso.base-url}") String accesoUrl) {
        this.reportsClient = reportsClient;
        this.communicationsClient = communicationsClient;
        this.accesoUrl = accesoUrl;
    }

    @GetMapping
    public String page(
            @AuthenticationPrincipal AuthenticatedIdentity identity,
            HttpServletRequest request,
            @RequestAttribute(name = "_csrf", required = false) CsrfToken csrf,
            @RequestParam(name = "estado", defaultValue = "ALL") String estado,
            @RequestParam(name = "categoria", defaultValue = "ALL") String categoria,
            @RequestParam(name = "prueba", defaultValue = "ALL") String prueba,
            @RequestParam(name = "orden", defaultValue = "RECIENTES") String orden,
            @RequestParam(name = "q", defaultValue = "") String q,
            @RequestParam(name = "page", defaultValue = "0") int page,
            Model model) {
        String token = (String) request.getAttribute(RemoteAccessAuthenticationFilter.TOKEN_ATTRIBUTE);
        String selectedStatus = normalizeStatusFilter(estado);
        String selectedCategory = normalizeCategoryFilter(categoria);
        String selectedProof = normalizeProofFilter(prueba);
        String selectedOrder = normalizeOrderFilter(orden);
        String query = q == null ? "" : q.trim();

        model.addAttribute("identity", identity);
        model.addAttribute("csrfToken", csrf);
        model.addAttribute("serviciosUrl", accesoUrl + "/servicios");
        model.addAttribute("selectedStatus", selectedStatus);
        model.addAttribute("selectedCategory", selectedCategory);
        model.addAttribute("selectedProof", selectedProof);
        model.addAttribute("selectedOrder", selectedOrder);
        model.addAttribute("searchQuery", query);

        try {
            List<UserReport> allReports = reportsClient.listWalletReports(token);
            long openCount = allReports.stream()
                    .filter(r -> "ABIERTO".equals(r.estado()) || "EN_REVISION".equals(r.estado()))
                    .count();

            List<UserReport> filtered = allReports.stream()
                    .filter(r -> "ALL".equals(selectedStatus) || selectedStatus.equals(r.estado()))
                    .filter(r -> matchesCategory(r, selectedCategory))
                    .filter(r -> matchesProof(r, selectedProof))
                    .filter(r -> matchesQuery(r, query))
                    .sorted("ANTIGUOS".equals(selectedOrder)
                            ? Comparator.comparing(UserReport::createdAt, Comparator.nullsLast(Comparator.naturalOrder()))
                            : Comparator.comparing(UserReport::createdAt, Comparator.nullsLast(Comparator.reverseOrder())))
                    .toList();

            int total = filtered.size();
            int totalPages = total == 0 ? 1 : (int) Math.ceil((double) total / PAGE_SIZE);
            int safePage = Math.max(0, Math.min(page, totalPages - 1));
            int from = safePage * PAGE_SIZE;
            int to = Math.min(from + PAGE_SIZE, total);

            model.addAttribute("reports", filtered.subList(from, to));
            model.addAttribute("totalReports", total);
            model.addAttribute("allReportsCount", allReports.size());
            model.addAttribute("openCount", openCount);
            model.addAttribute("currentPage", safePage);
            model.addAttribute("totalPages", totalPages);
            model.addAttribute("hasPrevious", safePage > 0);
            model.addAttribute("hasNext", safePage + 1 < totalPages);
            model.addAttribute("reportsUnavailable", false);
        } catch (RestClientException | IllegalStateException exception) {
            LOGGER.warn("No se pudieron cargar los reportes de usuarios de Billetera.", exception);
            model.addAttribute("reports", List.of());
            model.addAttribute("totalReports", 0);
            model.addAttribute("allReportsCount", 0);
            model.addAttribute("openCount", 0L);
            model.addAttribute("currentPage", 0);
            model.addAttribute("totalPages", 1);
            model.addAttribute("hasPrevious", false);
            model.addAttribute("hasNext", false);
            model.addAttribute("reportsUnavailable", true);
        }
        return "admin-reportes-usuarios-billetera";
    }

    @PostMapping("/actualizar")
    public String update(
            HttpServletRequest request,
            @RequestParam String id,
            @RequestParam String estado,
            @RequestParam(required = false, defaultValue = "") String nota,
            @RequestParam(name = "enviarMensaje", defaultValue = "true") boolean enviarMensaje,
            @RequestParam(name = "archivo", required = false) MultipartFile archivo,
            @RequestParam(name = "filtroEstado", defaultValue = "ALL") String filtroEstado,
            @RequestParam(name = "filtroCategoria", defaultValue = "ALL") String filtroCategoria,
            @RequestParam(name = "filtroPrueba", defaultValue = "ALL") String filtroPrueba,
            @RequestParam(name = "filtroOrden", defaultValue = "RECIENTES") String filtroOrden,
            @RequestParam(name = "filtroQuery", defaultValue = "") String filtroQuery,
            @RequestParam(name = "page", defaultValue = "0") int page,
            RedirectAttributes redirect) {
        String token = (String) request.getAttribute(RemoteAccessAuthenticationFilter.TOKEN_ATTRIBUTE);
        redirect.addAttribute("estado", normalizeStatusFilter(filtroEstado));
        redirect.addAttribute("categoria", normalizeCategoryFilter(filtroCategoria));
        redirect.addAttribute("prueba", normalizeProofFilter(filtroPrueba));
        redirect.addAttribute("orden", normalizeOrderFilter(filtroOrden));
        if (StringUtils.hasText(filtroQuery)) {
            redirect.addAttribute("q", filtroQuery.trim());
        }
        redirect.addAttribute("page", Math.max(0, page));

        EncodedAttachment attachment = null;
        if (archivo != null && !archivo.isEmpty()) {
            try {
                attachment = encodeAttachment(archivo);
            } catch (IllegalArgumentException exception) {
                redirect.addFlashAttribute("error", exception.getMessage());
                return "redirect:/admin/reportes-usuarios";
            }
        }

        String fullNote = nota == null ? "" : nota.trim();
        String noteForReport = fullNote.length() > 500 ? fullNote.substring(0, 500) : fullNote;

        try {
            UserReport updated = reportsClient.updateWalletReport(token, id, estado, noteForReport);
            boolean sentToInbox = false;
            if (enviarMensaje && updated != null && StringUtils.hasText(updated.usuarioId())) {
                sentToInbox = notifyInbox(token, updated, fullNote, attachment);
            }
            if (sentToInbox) {
                redirect.addFlashAttribute("message", attachment != null
                        ? "Revisión guardada, respuesta y archivo adjunto enviados al usuario en Comunicaciones."
                        : "Revisión guardada y respuesta enviada al usuario en Comunicaciones.");
            } else {
                redirect.addFlashAttribute("message", "Revisión del reporte actualizada.");
            }
        } catch (RestClientResponseException exception) {
            redirect.addFlashAttribute("error", "No se pudo actualizar el reporte (HTTP " + exception.getStatusCode().value() + ").");
        } catch (RestClientException | IllegalStateException exception) {
            LOGGER.warn("Error al actualizar el reporte {} en Acceso.", id, exception);
            redirect.addFlashAttribute("error", "No se pudo conectar para guardar la revisión.");
        }
        return "redirect:/admin/reportes-usuarios";
    }

    private boolean notifyInbox(String token, UserReport report, String nota, EncodedAttachment attachment) {
        try {
            String statusLabel = switch (report.estado()) {
                case "EN_REVISION" -> "En revisión";
                case "RESUELTO" -> "Resuelto";
                case "DESCARTADO" -> "Descartado";
                default -> report.estado();
            };
            String body = "Actualización sobre tu reporte de Billetera (operación " + report.operacionId() + ").\n\n"
                    + "Estado actual: " + statusLabel
                    + (StringUtils.hasText(nota) ? "\nRespuesta del equipo de Billetera: " + nota : "");
            if (body.length() > 3000) {
                body = body.substring(0, 2997) + "...";
            }
            String subject = "Respuesta a tu reporte de Billetera · " + statusLabel;
            communicationsClient.send(token, new CommunicationsClient.SendMessageRequest(
                    report.usuarioId(),
                    report.nombreUsuario(),
                    subject,
                    body,
                    attachment != null ? attachment.dataUri() : null,
                    attachment != null ? attachment.contentType() : null,
                    "IMPORTANTE",
                    SERVICE_CODE));
            return true;
        } catch (RestClientException exception) {
            LOGGER.warn("Se actualizó el reporte {}, pero falló el envío de aviso a Comunicaciones.", report.id(), exception);
            return false;
        }
    }

    private static EncodedAttachment encodeAttachment(MultipartFile file) {
        if (file.getSize() > MAX_IMAGE_BYTES) {
            throw new IllegalArgumentException("El archivo adjunto no puede pesar más de 2 MB.");
        }
        try {
            byte[] bytes = file.getBytes();
            String contentType = validatedImageType(bytes);
            if (contentType == null) {
                throw new IllegalArgumentException("Adjunta una imagen PNG o JPG válida de hasta 2 MB.");
            }
            String dataUri = "data:" + contentType + ";base64," + Base64.getEncoder().encodeToString(bytes);
            return new EncodedAttachment(dataUri, contentType);
        } catch (IOException exception) {
            throw new IllegalArgumentException("No se pudo leer el archivo adjunto.");
        }
    }

    private static String validatedImageType(byte[] bytes) throws IOException {
        if (bytes == null || bytes.length < 8) {
            return null;
        }
        String expectedType = null;
        String expectedFormat = null;
        if (bytes[0] == (byte) 0x89 && bytes[1] == 0x50 && bytes[2] == 0x4e && bytes[3] == 0x47
                && bytes[4] == 0x0d && bytes[5] == 0x0a && bytes[6] == 0x1a && bytes[7] == 0x0a) {
            expectedType = "image/png";
            expectedFormat = "png";
        } else if (bytes[0] == (byte) 0xff && bytes[1] == (byte) 0xd8 && bytes[2] == (byte) 0xff) {
            expectedType = "image/jpeg";
            expectedFormat = "jpeg";
        }
        if (expectedType == null) {
            return null;
        }
        try (ImageInputStream input = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            if (input == null) {
                return null;
            }
            Iterator<ImageReader> readers = ImageIO.getImageReadersByFormatName(expectedFormat);
            if (!readers.hasNext()) {
                return null;
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(input, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (width < 1 || height < 1 || width > 5000 || height > 5000
                        || (long) width * height > 12_000_000L) {
                    return null;
                }
            } finally {
                reader.dispose();
            }
        }
        return expectedType;
    }

    private static boolean matchesCategory(UserReport report, String category) {
        if ("ALL".equals(category)) {
            return true;
        }
        String text = (safe(report.motivo()) + " " + safe(report.detalle()) + " " + safe(report.operacionId()))
                .toLowerCase(Locale.ROOT);
        return switch (category) {
            case "RECARGAS_MOVILES" -> containsAny(text, "recarga movil", "recarga móvil", "movil", "móvil", "operador", "paquete", "claro", "movistar", "tigo", "wom", "linea", "línea");
            case "TRANSPORTE" -> containsAny(text, "transporte", "transcaribe", "transmilenio", "transmetro", "pasaje", "sitm", "bus", "tarjeta transporte");
            case "ERROR_RECARGA" -> containsAny(text, "error de recarga", "recarga", "no se acredit", "no acredit", "saldo", "fallo", "pendiente");
            case "NO_RECONOZCO" -> containsAny(text, "no reconozco", "desconocid", "no autoriz", "fraude", "sospechos");
            case "COBRO_DUPLICADO" -> containsAny(text, "duplicad", "doble cobro", "cobro doble", "dos veces");
            case "MONTO_INCORRECTO" -> containsAny(text, "monto", "valor", "tarifa", "diferencia", "incorrect");
            case "OTROS" -> !matchesAnyKnownCategory(text) || text.contains("otro");
            default -> true;
        };
    }

    private static boolean matchesAnyKnownCategory(String text) {
        return containsAny(text,
                "recarga movil", "recarga móvil", "movil", "móvil", "operador", "paquete", "claro", "movistar", "tigo", "wom", "linea", "línea",
                "transporte", "transcaribe", "transmilenio", "transmetro", "pasaje", "sitm", "bus", "tarjeta transporte",
                "error de recarga", "recarga", "no se acredit", "no acredit", "saldo", "fallo", "pendiente",
                "no reconozco", "desconocid", "no autoriz", "fraude", "sospechos",
                "duplicad", "doble cobro", "cobro doble", "dos veces",
                "monto", "valor", "tarifa", "diferencia", "incorrect");
    }

    private static boolean matchesProof(UserReport report, String proof) {
        boolean hasProof = StringUtils.hasText(report.imagenData());
        return switch (proof) {
            case "CON_PRUEBA" -> hasProof;
            case "SIN_PRUEBA" -> !hasProof;
            default -> true;
        };
    }

    private static boolean matchesQuery(UserReport report, String query) {
        if (!StringUtils.hasText(query)) {
            return true;
        }
        String needle = query.toLowerCase(Locale.ROOT);
        String haystack = (safe(report.nombreUsuario()) + " " + safe(report.correo()) + " "
                + safe(report.operacionId()) + " " + safe(report.motivo()) + " "
                + safe(report.detalle()) + " " + safe(report.notaRevision())).toLowerCase(Locale.ROOT);
        return haystack.contains(needle);
    }

    private static boolean containsAny(String text, String... keywords) {
        for (String keyword : keywords) {
            if (text.contains(keyword)) {
                return true;
            }
        }
        return false;
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }

    private static String normalizeStatusFilter(String value) {
        if (!StringUtils.hasText(value)) {
            return "ALL";
        }
        String normalized = value.trim().toUpperCase(Locale.ROOT);
        return List.of("ALL", "ABIERTO", "EN_REVISION", "RESUELTO", "DESCARTADO").contains(normalized)
                ? normalized : "ALL";
    }

    private static String normalizeCategoryFilter(String value) {
        if (!StringUtils.hasText(value)) {
            return "ALL";
        }
        String normalized = value.trim().toUpperCase(Locale.ROOT);
        return List.of("ALL", "RECARGAS_MOVILES", "TRANSPORTE", "ERROR_RECARGA",
                "NO_RECONOZCO", "COBRO_DUPLICADO", "MONTO_INCORRECTO", "OTROS").contains(normalized)
                ? normalized : "ALL";
    }

    private static String normalizeProofFilter(String value) {
        if (!StringUtils.hasText(value)) {
            return "ALL";
        }
        String normalized = value.trim().toUpperCase(Locale.ROOT);
        return List.of("ALL", "CON_PRUEBA", "SIN_PRUEBA").contains(normalized) ? normalized : "ALL";
    }

    private static String normalizeOrderFilter(String value) {
        if (!StringUtils.hasText(value)) {
            return "RECIENTES";
        }
        String normalized = value.trim().toUpperCase(Locale.ROOT);
        return List.of("RECIENTES", "ANTIGUOS").contains(normalized) ? normalized : "RECIENTES";
    }

    private record EncodedAttachment(String dataUri, String contentType) { }
}
