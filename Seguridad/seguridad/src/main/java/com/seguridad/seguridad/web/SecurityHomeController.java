package com.seguridad.seguridad.web;

import java.util.List;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;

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

    @PostMapping("/transaction-reports")
    public String reportTransaction(
            @AuthenticationPrincipal AuthenticatedIdentity identity,
            @RequestAttribute(RemoteAccessAuthenticationFilter.TOKEN_ATTRIBUTE) String token,
            @RequestParam String servicio,
            @RequestParam String operacionId,
            @RequestParam String motivo,
            @RequestParam(required = false, defaultValue = "") String detalle,
            RedirectAttributes redirect) {
        String service = servicio == null ? "" : servicio.trim().toUpperCase(java.util.Locale.ROOT);
        String operationId = operacionId == null ? "" : operacionId.trim();
        try {
            RecentFinancialActivityClient.Result activity = recentFinancialActivityClient.recent(token);
            boolean belongsToUser = activity.transactions().stream()
                    .anyMatch(item -> service.equals(item.service()) && operationId.equals(item.operationId()));
            if (!belongsToUser) {
                redirect.addFlashAttribute("error", "No se encontró esa operación en tu actividad reciente.");
                return "redirect:/#financial-activity";
            }
            accountSecurityClient.createTransactionReport(token, service, operationId, motivo, detalle);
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
        return "redirect:/#financial-activity";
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
            Model model) {
        csrf.getToken();
        model.addAttribute("identity", identity);
        model.addAttribute("csrf", csrf);
        int requestedPage = Math.max(0, page);
        try {
            AccountSecurityClient.ActivityPage result = accountSecurityClient.securityEventHistory(token, requestedPage);
            List<ActivityRow> rows = activityRows(result.events());
            model.addAttribute("activityEvents", rows);
            model.addAttribute("activityPage", result.page());
            model.addAttribute("activityTotalPages", result.totalPages());
            model.addAttribute("activityCount", result.totalEvents());
            model.addAttribute("activityHasPrevious", result.page() > 0);
            model.addAttribute("activityHasNext", result.page() + 1 < result.totalPages());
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
        return "redirect:/";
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
        return "redirect:/";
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

    public record SessionRow(String id, String deviceLabel, LocalDateTime createdAt,
            LocalDateTime lastActivityAt, boolean current) { }
    public record ActivityRow(String type, String description, LocalDateTime occurredAt) { }
}
