package com.Servicio.Acceso.web;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import com.Servicio.Acceso.model.SecurityTransactionReport;
import com.Servicio.Acceso.repository.SecurityTransactionReportRepository;
import com.Servicio.Acceso.security.AuthenticatedUserPrincipal;
import com.Servicio.Acceso.service.SecurityActivityService;
import com.Servicio.Acceso.service.SecurityAlertService;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@RestController
@RequestMapping("/api/internal/account-security/transaction-reports")
public class SecurityTransactionReportApiController {

    private final SecurityTransactionReportRepository reports;
    private final SecurityActivityService activity;
    private final SecurityAlertService alerts;
    private final byte[] serviceKey;

    public SecurityTransactionReportApiController(
            SecurityTransactionReportRepository reports,
            SecurityActivityService activity,
            SecurityAlertService alerts,
            @Value("${app.internal.account-security-api-key}") String serviceKey) {
        if (!StringUtils.hasText(serviceKey)) {
            throw new IllegalArgumentException("ACCOUNT_SECURITY_API_KEY debe tener un valor.");
        }
        this.reports = reports;
        this.activity = activity;
        this.alerts = alerts;
        this.serviceKey = serviceKey.getBytes(StandardCharsets.UTF_8);
    }

    @PostMapping
    public ReportResponse create(
            @AuthenticationPrincipal AuthenticatedUserPrincipal principal,
            @RequestHeader(name = AccountSecurityApiController.SERVICE_KEY_HEADER, required = false) String suppliedKey,
            @Valid @RequestBody CreateReportRequest request) {
        requireServiceKey(suppliedKey);
        String service = normalizeService(request.servicio());
        String operationId = request.operacionId().trim();
        if (reports.existsByUsuarioIdAndServicioAndOperacionIdAndEstadoIn(
                principal.id(), service, operationId,
                List.of(SecurityTransactionReport.OPEN, SecurityTransactionReport.IN_REVIEW))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Ya existe un reporte abierto para esta operación.");
        }

        SecurityTransactionReport report = new SecurityTransactionReport();
        report.setUsuarioId(principal.id());
        report.setCorreo(principal.email());
        report.setNombreUsuario(principal.name());
        report.setServicio(service);
        report.setOperacionId(operationId);
        report.setMotivo(request.motivo().trim());
        report.setDetalle(request.detalle() == null ? "" : request.detalle().trim());
        report.setImagenData(normalizeImageData(request.imagenData()));
        report.setEstado(SecurityTransactionReport.OPEN);
        report.setCreatedAt(Instant.now());
        report.setUpdatedAt(report.getCreatedAt());
        ReportResponse response = toResponse(reports.insert(report));
        activity.record(principal.email(), "TRANSACTION_REPORTED",
                "Reportaste una operación de " + service + " (" + operationId + ").");
        alerts.notify(principal.email(), "Recibimos tu reporte de la operación " + operationId
                + " de " + service + ". Puedes consultar su estado en Seguridad.");
        return response;
    }

    @GetMapping
    public List<ReportResponse> mine(
            @AuthenticationPrincipal AuthenticatedUserPrincipal principal,
            @RequestHeader(name = AccountSecurityApiController.SERVICE_KEY_HEADER, required = false) String suppliedKey) {
        requireServiceKey(suppliedKey);
        return reports.findTop50ByUsuarioIdOrderByCreatedAtDesc(principal.id()).stream()
                .map(SecurityTransactionReportApiController::toResponse).toList();
    }

    @GetMapping("/admin")
    public List<ReportResponse> queue(
            @AuthenticationPrincipal AuthenticatedUserPrincipal principal,
            @RequestHeader(name = AccountSecurityApiController.SERVICE_KEY_HEADER, required = false) String suppliedKey) {
        requireServiceKey(suppliedKey);
        requireAdministrator(principal);
        return reports.findTop200ByOrderByCreatedAtDesc().stream()
                .map(SecurityTransactionReportApiController::toResponse).toList();
    }

    @GetMapping("/billetera")
    public List<ReportResponse> walletQueue(
            @AuthenticationPrincipal AuthenticatedUserPrincipal principal,
            @RequestHeader(name = AccountSecurityApiController.SERVICE_KEY_HEADER, required = false) String suppliedKey) {
        requireServiceKey(suppliedKey);
        requireWalletModeratorOrAdmin(principal);
        return reports.findTop200ByServicioOrderByCreatedAtDesc("BILLETERA").stream()
                .map(SecurityTransactionReportApiController::toResponse).toList();
    }

    @PatchMapping("/billetera")
    @PostMapping("/billetera/actualizar")
    public ReportResponse updateWalletReport(
            @AuthenticationPrincipal AuthenticatedUserPrincipal principal,
            @RequestHeader(name = AccountSecurityApiController.SERVICE_KEY_HEADER, required = false) String suppliedKey,
            @Valid @RequestBody UpdateReportRequest request) {
        requireServiceKey(suppliedKey);
        requireWalletModeratorOrAdmin(principal);
        SecurityTransactionReport report = reports.findById(request.id())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (!"BILLETERA".equalsIgnoreCase(report.getServicio())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Solo puedes gestionar reportes de Billetera.");
        }
        return applyReportUpdate(report, request);
    }

    @PatchMapping("/admin")
    public ReportResponse update(
            @AuthenticationPrincipal AuthenticatedUserPrincipal principal,
            @RequestHeader(name = AccountSecurityApiController.SERVICE_KEY_HEADER, required = false) String suppliedKey,
            @Valid @RequestBody UpdateReportRequest request) {
        requireServiceKey(suppliedKey);
        requireAdministrator(principal);
        SecurityTransactionReport report = reports.findById(request.id())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        return applyReportUpdate(report, request);
    }

    private ReportResponse applyReportUpdate(SecurityTransactionReport report, UpdateReportRequest request) {
        if (!List.of(SecurityTransactionReport.IN_REVIEW, SecurityTransactionReport.RESOLVED,
                SecurityTransactionReport.REJECTED).contains(request.estado())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Estado de reporte no válido.");
        }
        String note = request.nota() == null ? "" : request.nota().trim();
        if (note.length() > 500) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La nota no puede superar 500 caracteres.");
        }
        report.setEstado(request.estado());
        report.setNotaRevision(note);
        report.setUpdatedAt(Instant.now());
        ReportResponse response = toResponse(reports.save(report));
        activity.record(report.getCorreo(), "TRANSACTION_REPORT_UPDATED",
                "El estado de tu reporte " + report.getId() + " cambió a " + report.getEstado() + ".");
        alerts.notify(report.getCorreo(), "El reporte de la operación " + report.getOperacionId()
                + " ahora está " + report.getEstado() + (note.isBlank() ? "." : ". Nota: " + note));
        return response;
    }

    private void requireServiceKey(String suppliedKey) {
        if (suppliedKey == null || !MessageDigest.isEqual(
                serviceKey, suppliedKey.getBytes(StandardCharsets.UTF_8))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Servicio no autorizado.");
        }
    }

    private static void requireAdministrator(AuthenticatedUserPrincipal principal) {
        if (principal == null || !"ROLE_ADMIN".equals(principal.role())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
    }

    private static void requireWalletModeratorOrAdmin(AuthenticatedUserPrincipal principal) {
        if (principal == null) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        boolean admin = "ROLE_ADMIN".equals(principal.role());
        boolean walletModerator = "ROLE_MODERATOR".equals(principal.role())
                && "BILLETERA".equalsIgnoreCase(principal.serviceAssignment());
        if (!admin && !walletModerator) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Solo moderadores de Billetera o administradores pueden gestionar estos reportes.");
        }
    }

    private static String normalizeService(String value) {
        String service = value.trim().toUpperCase(java.util.Locale.ROOT);
        if (!List.of("BILLETERA", "RECARGAS").contains(service)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Servicio de operación no válido.");
        }
        return service;
    }

    private static String normalizeImageData(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        String trimmed = value.trim();
        if (!(trimmed.startsWith("data:image/png;base64,") || trimmed.startsWith("data:image/jpeg;base64,"))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Formato de imagen de prueba no válido.");
        }
        if (trimmed.length() > 3_000_000) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La imagen de prueba supera el límite permitido.");
        }
        return trimmed;
    }

    private static ReportResponse toResponse(SecurityTransactionReport report) {
        return new ReportResponse(report.getId(), report.getUsuarioId(), report.getCorreo(),
                report.getNombreUsuario(), report.getServicio(), report.getOperacionId(), report.getMotivo(),
                report.getDetalle(), report.getImagenData(), report.getEstado(), report.getNotaRevision(),
                report.getCreatedAt(), report.getUpdatedAt());
    }

    public record CreateReportRequest(
            @NotBlank @Size(max = 20) String servicio,
            @NotBlank @Size(max = 120) String operacionId,
            @NotBlank @Size(max = 80) String motivo,
            @Size(max = 1000) String detalle,
            @Size(max = 3_000_000) String imagenData) { }

    public record UpdateReportRequest(
            @NotBlank String id,
            @NotBlank String estado,
            @Size(max = 500) String nota) { }

    public record ReportResponse(
            String id, String usuarioId, String correo, String nombreUsuario,
            String servicio, String operacionId, String motivo, String detalle,
            String imagenData, String estado, String notaRevision, Instant createdAt, Instant updatedAt) { }
}
