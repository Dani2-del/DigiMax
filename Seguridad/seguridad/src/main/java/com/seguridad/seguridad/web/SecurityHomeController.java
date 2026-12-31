package com.seguridad.seguridad.web;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Base64;
import java.util.List;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import javax.imageio.ImageIO;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.stereotype.Controller;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import com.seguridad.seguridad.security.AuthenticatedIdentity;
import com.seguridad.seguridad.security.RemoteAccessAuthenticationFilter;
import com.seguridad.seguridad.service.AccessSessionsClient;
import com.seguridad.seguridad.service.AccountSecurityClient;
import com.seguridad.seguridad.service.RecentFinancialActivityClient;

import jakarta.servlet.http.HttpServletResponse;

@Controller
public class SecurityHomeController {

    private static final Logger log = LoggerFactory.getLogger(SecurityHomeController.class);

    private final AccessSessionsClient sessionsClient;
    private final AccountSecurityClient accountSecurityClient;
    private final RecentFinancialActivityClient recentFinancialActivityClient;
    private final String accessUrl;
    private final boolean secureCookie;

    public SecurityHomeController(AccessSessionsClient sessionsClient, AccountSecurityClient accountSecurityClient,
            RecentFinancialActivityClient recentFinancialActivityClient,
            @Value("${app.acceso.base-url}") String accessUrl,
            @Value("${app.cookie.secure:false}") boolean secureCookie) {
        this.sessionsClient = sessionsClient;
        this.accountSecurityClient = accountSecurityClient;
        this.recentFinancialActivityClient = recentFinancialActivityClient;
        this.accessUrl = accessUrl;
        this.secureCookie = secureCookie;
    }

    @ModelAttribute("accesoUrl")
    public String accessUrl() {
        return accessUrl;
    }

    @GetMapping("/")
    public String home(
            @AuthenticationPrincipal AuthenticatedIdentity identity,
            @RequestAttribute(RemoteAccessAuthenticationFilter.TOKEN_ATTRIBUTE) String token,
            @RequestAttribute("_csrf") CsrfToken csrf,
            Model model) {
        csrf.getToken();
        model.addAttribute("identity", identity);
        model.addAttribute("accesoUrl", accessUrl);
        model.addAttribute("csrf", csrf);
        try {
            model.addAttribute("sessions", sessionRows(sessionsClient.activeSessions(token)));
            model.addAttribute("accessUnavailable", false);
        } catch (RestClientException | IllegalStateException exception) {
            logDashboardFailure("active sessions", "GET /api/account/sessions (Access)", exception);
            model.addAttribute("sessions", List.of());
            model.addAttribute("accessUnavailable", true);
        }
        try {
            AccountSecurityClient.ActivityPage activityPage = accountSecurityClient.securityEventHistory(token, 0);
            model.addAttribute("activityEvents", activityRows(activityPage.events()));
            model.addAttribute("activityCount", activityPage.totalEvents());
            model.addAttribute("activityUnavailable", false);
        } catch (RestClientException | IllegalStateException exception) {
            logDashboardFailure("security activity", "GET /api/internal/account-security/events/history (Access)", exception);
            model.addAttribute("activityEvents", List.of());
            model.addAttribute("activityCount", 0L);
            model.addAttribute("activityUnavailable", true);
        }
        try {
            model.addAttribute("mfa", accountSecurityClient.mfaStatus(token));
            model.addAttribute("mfaUnavailable", false);
        } catch (RestClientException | IllegalStateException exception) {
            logDashboardFailure("protection status", "GET /api/internal/account-security/mfa/status (Access)", exception);
            model.addAttribute("mfa", null);
            model.addAttribute("mfaUnavailable", true);
        }
        RecentFinancialActivityClient.Result financialActivity = recentFinancialActivityClient.recent(token);
        model.addAttribute("financialTransactions", financialActivity.transactions());
        model.addAttribute("walletTransactionsUnavailable", financialActivity.walletUnavailable());
        model.addAttribute("rechargeTransactionsUnavailable", financialActivity.rechargesUnavailable());
        model.addAttribute("financialActivityUnavailable",
                financialActivity.walletUnavailable() && financialActivity.rechargesUnavailable());
        try {
            model.addAttribute("transactionReports", accountSecurityClient.myTransactionReports(token));
            model.addAttribute("transactionReportsUnavailable", false);
        } catch (RestClientException | IllegalStateException exception) {
            logDashboardFailure("transaction reports", "GET /api/internal/account-security/transaction-reports (Access)", exception);
            model.addAttribute("transactionReports", List.of());
            model.addAttribute("transactionReportsUnavailable", true);
        }
        return "security/sessions";
    }

    @GetMapping("/movements")
    public String movements(
            @AuthenticationPrincipal AuthenticatedIdentity identity,
            @RequestAttribute(RemoteAccessAuthenticationFilter.TOKEN_ATTRIBUTE) String token,
            @RequestAttribute("_csrf") CsrfToken csrf,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "") String q,
            @RequestParam(defaultValue = "ALL") String servicio,
            @RequestParam(defaultValue = "ALL") String tipo,
            Model model) {
        csrf.getToken();
        model.addAttribute("identity", identity);
        model.addAttribute("csrf", csrf);
        RecentFinancialActivityClient.Result financialActivity = recentFinancialActivityClient.all(token);

        String normalizedQuery = q == null ? "" : q.trim();
        String normalizedService = servicio == null ? "ALL" : servicio.trim().toUpperCase(java.util.Locale.ROOT);
        if (!List.of("ALL", "BILLETERA", "RECARGAS").contains(normalizedService)) normalizedService = "ALL";
        String normalizedType = tipo == null ? "ALL" : tipo.trim().toUpperCase(java.util.Locale.ROOT);
        if (!List.of("ALL", "ABONO", "CONSUMO", "RECARGA").contains(normalizedType)) normalizedType = "ALL";

        final String queryLower = normalizedQuery.toLowerCase(java.util.Locale.ROOT);
        final String serviceFilter = normalizedService;
        final String typeFilter = normalizedType;

        List<RecentFinancialActivityClient.Transaction> filtered = financialActivity.transactions().stream()
                .filter(tx -> "ALL".equals(serviceFilter) || serviceFilter.equalsIgnoreCase(tx.service()))
                .filter(tx -> matchesMovementType(tx, typeFilter))
                .filter(tx -> queryLower.isEmpty() || matchesMovementQuery(tx, queryLower))
                .toList();

        int pageSize = 10;
        int totalItems = filtered.size();
        int totalPages = totalItems == 0 ? 0 : (int) Math.ceil((double) totalItems / pageSize);
        int safePage = totalPages == 0 ? 0 : Math.min(Math.max(0, page), totalPages - 1);
        int fromIndex = safePage * pageSize;
        int toIndex = Math.min(fromIndex + pageSize, totalItems);
        List<RecentFinancialActivityClient.Transaction> pageItems =
                fromIndex < totalItems ? filtered.subList(fromIndex, toIndex) : List.of();

        model.addAttribute("financialTransactions", pageItems);
        model.addAttribute("totalTransactions", totalItems);
        model.addAttribute("allTransactionsCount", financialActivity.transactions().size());
        model.addAttribute("currentPage", safePage);
        model.addAttribute("totalPages", totalPages);
        model.addAttribute("hasPrevious", safePage > 0);
        model.addAttribute("hasNext", safePage + 1 < totalPages);
        model.addAttribute("searchQuery", normalizedQuery);
        model.addAttribute("selectedService", normalizedService);
        model.addAttribute("selectedType", normalizedType);
        model.addAttribute("walletTransactionsUnavailable", financialActivity.walletUnavailable());
        model.addAttribute("rechargeTransactionsUnavailable", financialActivity.rechargesUnavailable());
        model.addAttribute("financialActivityUnavailable",
                financialActivity.walletUnavailable() && financialActivity.rechargesUnavailable());
        try {
            model.addAttribute("transactionReports", accountSecurityClient.myTransactionReports(token));
            model.addAttribute("transactionReportsUnavailable", false);
        } catch (RestClientException | IllegalStateException exception) {
            logDashboardFailure("transaction reports", "GET /api/internal/account-security/transaction-reports (Access)", exception);
            model.addAttribute("transactionReports", List.of());
            model.addAttribute("transactionReportsUnavailable", true);
        }
        return "security/movements";
    }

    @GetMapping("/my-reports")
    public String myReports(
            @AuthenticationPrincipal AuthenticatedIdentity identity,
            @RequestAttribute(RemoteAccessAuthenticationFilter.TOKEN_ATTRIBUTE) String token,
            Model model) {
        model.addAttribute("identity", identity);
        try {
            model.addAttribute("transactionReports", accountSecurityClient.myTransactionReports(token));
            model.addAttribute("transactionReportsUnavailable", false);
        } catch (RestClientException | IllegalStateException exception) {
            logDashboardFailure("transaction reports", "GET /api/internal/account-security/transaction-reports (Access)", exception);
            model.addAttribute("transactionReports", List.of());
            model.addAttribute("transactionReportsUnavailable", true);
        }
        return "security/my-reports";
    }

    private static boolean matchesMovementType(RecentFinancialActivityClient.Transaction tx, String typeFilter) {
        if ("ALL".equals(typeFilter)) return true;
        String label = tx.label() == null ? "" : tx.label().toUpperCase(java.util.Locale.ROOT);
        if ("RECARGA".equals(typeFilter)) {
            return "RECARGAS".equalsIgnoreCase(tx.service()) || label.contains("RECARGA") || label.contains("CARGA");
        }
        return label.contains(typeFilter);
    }

    private static boolean matchesMovementQuery(RecentFinancialActivityClient.Transaction tx, String queryLower) {
        return (tx.label() != null && tx.label().toLowerCase(java.util.Locale.ROOT).contains(queryLower))
                || (tx.description() != null && tx.description().toLowerCase(java.util.Locale.ROOT).contains(queryLower))
                || (tx.operationId() != null && tx.operationId().toLowerCase(java.util.Locale.ROOT).contains(queryLower))
                || (tx.status() != null && tx.status().toLowerCase(java.util.Locale.ROOT).contains(queryLower));
    }

    @GetMapping("/sessions")
    public String activeSessions(
            @AuthenticationPrincipal AuthenticatedIdentity identity,
            @RequestAttribute(RemoteAccessAuthenticationFilter.TOKEN_ATTRIBUTE) String token,
            @RequestAttribute("_csrf") CsrfToken csrf,
            Model model) {
        csrf.getToken();
        model.addAttribute("identity", identity);
        model.addAttribute("csrf", csrf);
        try {
            model.addAttribute("sessions", sessionRows(sessionsClient.activeSessions(token)));
            model.addAttribute("accessUnavailable", false);
        } catch (RestClientException | IllegalStateException exception) {
            logDashboardFailure("active sessions", "GET /api/account/sessions (Access)", exception);
            model.addAttribute("sessions", List.of());
            model.addAttribute("accessUnavailable", true);
        }
        return "security/active-sessions";
    }

    @GetMapping("/protection")
    public String protection(
            @AuthenticationPrincipal AuthenticatedIdentity identity,
            @RequestAttribute(RemoteAccessAuthenticationFilter.TOKEN_ATTRIBUTE) String token,
            Model model) {
        model.addAttribute("identity", identity);
        try {
            model.addAttribute("mfa", accountSecurityClient.mfaStatus(token));
            model.addAttribute("mfaUnavailable", false);
        } catch (RestClientException | IllegalStateException exception) {
            logDashboardFailure("protection status", "GET /api/internal/account-security/mfa/status (Access)", exception);
            model.addAttribute("mfa", null);
            model.addAttribute("mfaUnavailable", true);
        }
        return "security/protection";
    }

    @PostMapping("/transaction-reports")
    public String reportTransaction(
            @AuthenticationPrincipal AuthenticatedIdentity identity,
            @RequestAttribute(RemoteAccessAuthenticationFilter.TOKEN_ATTRIBUTE) String token,
            @RequestParam String servicio,
            @RequestParam String operacionId,
            @RequestParam String motivo,
            @RequestParam(required = false, defaultValue = "") String detalle,
            @RequestParam(name = "imagen", required = false) MultipartFile imagen,
            RedirectAttributes redirect) {
        String service = servicio == null ? "" : servicio.trim().toUpperCase(java.util.Locale.ROOT);
        String operationId = operacionId == null ? "" : operacionId.trim();
        try {
            RecentFinancialActivityClient.Result activity = recentFinancialActivityClient.all(token);
            boolean belongsToUser = activity.transactions().stream()
                    .anyMatch(item -> service.equals(item.service()) && operationId.equals(item.operationId()));
            if (!belongsToUser) {
                redirect.addFlashAttribute("error", "No se encontró esa operación en tu actividad reciente.");
                return "redirect:/movements";
            }
            String imagenData = encodeProofImage(imagen);
            accountSecurityClient.createTransactionReport(token, service, operationId, motivo, detalle, imagenData);
            redirect.addFlashAttribute("message", "Recibimos tu reporte. Puedes seguir su estado en Seguridad.");
        } catch (RestClientResponseException exception) {
            if (exception.getStatusCode().value() == 409) {
                redirect.addFlashAttribute("error", "Ya existe un reporte abierto para esa operación.");
            } else {
                redirect.addFlashAttribute("error", "No se pudo guardar el reporte. Inténtalo de nuevo más tarde.");
            }
        } catch (RestClientException | IllegalStateException exception) {
            redirect.addFlashAttribute("error", "No se pudo conectar para registrar el reporte.");
        } catch (IllegalArgumentException exception) {
            redirect.addFlashAttribute("error", exception.getMessage());
        }
        return "redirect:/movements";
    }

    @GetMapping("/transaction-reports")
    public String transactionReportQueue(
            @AuthenticationPrincipal AuthenticatedIdentity identity,
            @RequestAttribute(RemoteAccessAuthenticationFilter.TOKEN_ATTRIBUTE) String token,
            Model model) {
        if (identity == null || !"ROLE_ADMIN".equals(identity.role())) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.FORBIDDEN);
        }
        try {
            model.addAttribute("reports", accountSecurityClient.transactionReportQueue(token));
            model.addAttribute("reportsUnavailable", false);
        } catch (RestClientException | IllegalStateException exception) {
            logDashboardFailure("transaction report queue", "GET /api/internal/account-security/transaction-reports/admin (Access)", exception);
            model.addAttribute("reports", List.of());
            model.addAttribute("reportsUnavailable", true);
        }
        model.addAttribute("identity", identity);
        return "security/transaction-reports";
    }

    @PostMapping("/transaction-reports/actualizar")
    public String updateTransactionReport(
            @AuthenticationPrincipal AuthenticatedIdentity identity,
            @RequestAttribute(RemoteAccessAuthenticationFilter.TOKEN_ATTRIBUTE) String token,
            @RequestParam String id,
            @RequestParam String estado,
            @RequestParam(required = false, defaultValue = "") String nota,
            RedirectAttributes redirect) {
        if (identity == null || !"ROLE_ADMIN".equals(identity.role())) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.FORBIDDEN);
        }
        try {
            accountSecurityClient.updateTransactionReport(token, id, estado, nota);
            redirect.addFlashAttribute("message", "Actualizamos el estado del reporte.");
        } catch (RestClientException | IllegalStateException exception) {
            redirect.addFlashAttribute("error", "No se pudo actualizar el reporte.");
        }
        return "redirect:/transaction-reports";
    }

    @GetMapping("/activity")
    public String activityHistory(
            @AuthenticationPrincipal AuthenticatedIdentity identity,
            @RequestAttribute(RemoteAccessAuthenticationFilter.TOKEN_ATTRIBUTE) String token,
            @RequestAttribute("_csrf") CsrfToken csrf,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "") String q,
            @RequestParam(defaultValue = "ALL") String tipo,
            Model model) {
        csrf.getToken();
        model.addAttribute("identity", identity);
        model.addAttribute("csrf", csrf);
        int requestedPage = Math.max(0, page);
        String normalizedQuery = q == null ? "" : q.trim();
        String normalizedType = tipo == null ? "ALL" : tipo.trim().toUpperCase(java.util.Locale.ROOT);
        if (!List.of("ALL", "LOGIN", "MFA", "ACCOUNT").contains(normalizedType)) {
            normalizedType = "ALL";
        }
        model.addAttribute("searchQuery", normalizedQuery);
        model.addAttribute("selectedType", normalizedType);

        boolean hasFilters = !normalizedQuery.isEmpty() || !"ALL".equals(normalizedType);
        try {
            if (!hasFilters) {
                AccountSecurityClient.ActivityPage result = accountSecurityClient.securityEventHistory(token, requestedPage);
                List<ActivityRow> rows = activityRows(result.events());
                model.addAttribute("activityEvents", rows);
                model.addAttribute("activityPage", result.page());
                model.addAttribute("activityTotalPages", result.totalPages());
                model.addAttribute("activityCount", result.totalEvents());
                model.addAttribute("activityHasPrevious", result.page() > 0);
                model.addAttribute("activityHasNext", result.page() + 1 < result.totalPages());
            } else {
                List<AccountSecurityClient.ActivityEvent> collected = new java.util.ArrayList<>();
                AccountSecurityClient.ActivityPage first = accountSecurityClient.securityEventHistory(token, 0);
                if (first.events() != null) collected.addAll(first.events());
                int maxPagesToScan = Math.min(first.totalPages(), 20);
                for (int p = 1; p < maxPagesToScan; p++) {
                    AccountSecurityClient.ActivityPage next = accountSecurityClient.securityEventHistory(token, p);
                    if (next.events() != null) collected.addAll(next.events());
                }
                final String queryLower = normalizedQuery.toLowerCase(java.util.Locale.ROOT);
                final String typeFilter = normalizedType;
                List<ActivityRow> filtered = activityRows(collected).stream()
                        .filter(row -> matchesActivityType(row, typeFilter))
                        .filter(row -> queryLower.isEmpty()
                                || (row.description() != null && row.description().toLowerCase(java.util.Locale.ROOT).contains(queryLower)))
                        .toList();
                int pageSize = 10;
                int total = filtered.size();
                int totalPages = total == 0 ? 0 : (int) Math.ceil((double) total / pageSize);
                int safePage = totalPages == 0 ? 0 : Math.min(requestedPage, totalPages - 1);
                int from = safePage * pageSize;
                int to = Math.min(from + pageSize, total);
                model.addAttribute("activityEvents", from < total ? filtered.subList(from, to) : List.of());
                model.addAttribute("activityPage", safePage);
                model.addAttribute("activityTotalPages", totalPages);
                model.addAttribute("activityCount", (long) total);
                model.addAttribute("activityHasPrevious", safePage > 0);
                model.addAttribute("activityHasNext", safePage + 1 < totalPages);
            }
            model.addAttribute("activityUnavailable", false);
        } catch (RestClientException | IllegalStateException exception) {
            logDashboardFailure("security activity history", "GET /api/internal/account-security/events/history (Access)", exception);
            model.addAttribute("activityEvents", List.of());
            model.addAttribute("activityPage", 0);
            model.addAttribute("activityTotalPages", 0);
            model.addAttribute("activityCount", 0L);
            model.addAttribute("activityHasPrevious", false);
            model.addAttribute("activityHasNext", false);
            model.addAttribute("activityUnavailable", true);
        }
        return "security/activity";
    }

    private static boolean matchesActivityType(ActivityRow row, String typeFilter) {
        if ("ALL".equals(typeFilter)) return true;
        String eventType = row.type() == null ? "" : row.type().toUpperCase(java.util.Locale.ROOT);
        String desc = row.description() == null ? "" : row.description().toLowerCase(java.util.Locale.ROOT);
        return switch (typeFilter) {
            case "LOGIN" -> eventType.contains("LOGIN") || desc.contains("inicio de sesi");
            case "MFA" -> eventType.contains("MFA") || desc.contains("segundo factor") || desc.contains("dos pasos");
            case "ACCOUNT" -> !eventType.contains("LOGIN") && !eventType.contains("MFA");
            default -> true;
        };
    }

    @PostMapping("/sessions/{sessionId}/close")
    public String closeOne(
            @RequestAttribute(RemoteAccessAuthenticationFilter.TOKEN_ATTRIBUTE) String token,
            @PathVariable String sessionId,
            RedirectAttributes redirect,
            HttpServletResponse response) {
        try {
            AccessSessionsClient.RevokeResult result = sessionsClient.closeOne(token, sessionId);
            if (result.currentSessionClosed()) {
                clearCookie(response);
                return "security/signed-out";
            }
            redirect.addFlashAttribute("message", "Cerramos esa sesión.");
        } catch (RestClientException | IllegalStateException exception) {
            redirect.addFlashAttribute("error", "No se pudo cerrar la sesión. Inténtalo nuevamente.");
        }
        return "redirect:/sessions";
    }

    @PostMapping("/sessions/close-current")
    public String closeCurrentSession(
            @RequestAttribute(RemoteAccessAuthenticationFilter.TOKEN_ATTRIBUTE) String token,
            RedirectAttributes redirect,
            HttpServletResponse response) {
        try {
            sessionsClient.closeCurrent(token);
            clearCookie(response);
            return "security/signed-out";
        } catch (RestClientException | IllegalStateException exception) {
            redirect.addFlashAttribute("error", "No se pudo cerrar esta sesión. Inténtalo nuevamente.");
            return "redirect:/";
        }
    }

    @PostMapping("/sessions/close-others")
    public String closeOthers(
            @RequestAttribute(RemoteAccessAuthenticationFilter.TOKEN_ATTRIBUTE) String token,
            RedirectAttributes redirect) {
        try {
            int count = sessionsClient.closeOthers(token).closedSessions();
            redirect.addFlashAttribute("message", "Cerramos " + count + " sesiones en otros dispositivos.");
        } catch (RestClientException | IllegalStateException exception) {
            redirect.addFlashAttribute("error", "No se pudieron cerrar las otras sesiones. Inténtalo nuevamente.");
        }
        return "redirect:/sessions";
    }

    @PostMapping("/sessions/close-all")
    public String closeAll(
            @RequestAttribute(RemoteAccessAuthenticationFilter.TOKEN_ATTRIBUTE) String token,
            HttpServletResponse response,
            RedirectAttributes redirect) {
        try {
            sessionsClient.closeAll(token);
            clearCookie(response);
            return "security/signed-out";
        } catch (RestClientException | IllegalStateException exception) {
            redirect.addFlashAttribute("error", "No se pudieron cerrar las sesiones. Inténtalo nuevamente.");
            return "redirect:/";
        }
    }

    private static List<SessionRow> sessionRows(List<AccessSessionsClient.SessionView> sessions) {
        if (sessions == null) {
            return List.of();
        }
        ZoneId zone = ZoneId.of("America/Bogota");
        return sessions.stream()
                .map(session -> new SessionRow(session.id(), deviceLabel(session.userAgent()),
                        LocalDateTime.ofInstant(session.createdAt(), zone),
                        LocalDateTime.ofInstant(session.lastActivityAt(), zone), session.current()))
                .toList();
    }

    private static List<ActivityRow> activityRows(List<AccountSecurityClient.ActivityEvent> events) {
        if (events == null) return List.of();
        ZoneId zone = ZoneId.of("America/Bogota");
        return events.stream()
                .filter(event -> event != null && event.occurredAt() != null)
                .sorted(java.util.Comparator.comparing(AccountSecurityClient.ActivityEvent::occurredAt).reversed())
                .map(event -> new ActivityRow(event.type(), event.description(),
                        LocalDateTime.ofInstant(event.occurredAt(), zone)))
                .toList();
    }

    private static void logDashboardFailure(String section, String operation, Exception exception) {
        Throwable rootCause = exception;
        while (rootCause.getCause() != null && rootCause.getCause() != rootCause) {
            rootCause = rootCause.getCause();
        }

        String detail;
        if (exception instanceof RestClientResponseException responseException) {
            detail = "HTTP " + responseException.getStatusCode().value();
        } else if (rootCause instanceof SocketTimeoutException) {
            detail = "read timed out";
        } else if (rootCause instanceof ConnectException) {
            detail = "connection failed";
        } else if (rootCause instanceof UnknownHostException) {
            detail = "host could not be resolved";
        } else {
            detail = rootCause.getClass().getSimpleName();
        }

        log.warn("Security dashboard section '{}' failed during {}: {} (exception={})",
                section, operation, detail, exception.getClass().getSimpleName());
    }

    private static String deviceLabel(String userAgent) {
        String value = userAgent == null ? "" : userAgent.toLowerCase(java.util.Locale.ROOT);
        String browser = value.contains("edg/") ? "Microsoft Edge"
                : value.contains("opr/") || value.contains("opera") ? "Opera"
                : value.contains("firefox/") ? "Firefox"
                : value.contains("chrome/") && !value.contains("chromium") ? "Google Chrome"
                : value.contains("safari/") && !value.contains("chrome/") ? "Safari"
                : "Navegador";
        String system = value.contains("android") ? "Android"
                : value.contains("iphone") || value.contains("ipad") ? "iOS"
                : value.contains("windows") ? "Windows"
                : value.contains("mac os") || value.contains("macintosh") ? "macOS"
                : value.contains("linux") ? "Linux"
                : "dispositivo desconocido";
        return browser + " · " + system;
    }

    private void clearCookie(HttpServletResponse response) {
        ResponseCookie cookie = ResponseCookie.from("JWT_TOKEN", "")
                .path("/")
                .httpOnly(true)
                .secure(secureCookie)
                .sameSite("Lax")
                .maxAge(0)
                .build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    private static String encodeProofImage(MultipartFile imagen) {
        if (imagen == null || imagen.isEmpty()) {
            return null;
        }
        if (imagen.getSize() > 2 * 1024 * 1024) {
            throw new IllegalArgumentException("La imagen de prueba no puede superar 2 MB.");
        }
        byte[] bytes;
        try {
            bytes = imagen.getBytes();
        } catch (IOException exception) {
            throw new IllegalArgumentException("No se pudo leer la imagen de prueba.");
        }
        String contentType = detectImageContentType(bytes);
        if (contentType == null) {
            throw new IllegalArgumentException("Solo se permiten imágenes PNG o JPG como prueba.");
        }
        try {
            BufferedImage decoded = ImageIO.read(new ByteArrayInputStream(bytes));
            if (decoded == null || decoded.getWidth() < 1 || decoded.getHeight() < 1
                    || decoded.getWidth() > 5000 || decoded.getHeight() > 5000
                    || (long) decoded.getWidth() * decoded.getHeight() > 12_000_000L) {
                throw new IllegalArgumentException("La imagen de prueba no es válida o es demasiado grande.");
            }
        } catch (IOException exception) {
            throw new IllegalArgumentException("No se pudo procesar la imagen de prueba.");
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

    public record SessionRow(String id, String deviceLabel, LocalDateTime createdAt,
            LocalDateTime lastActivityAt, boolean current) { }
    public record ActivityRow(String type, String description, LocalDateTime occurredAt) { }
}
