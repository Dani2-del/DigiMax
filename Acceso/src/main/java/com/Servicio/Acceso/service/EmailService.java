package com.Servicio.Acceso.service;

import java.time.Duration;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

import com.fasterxml.jackson.annotation.JsonInclude;

@Service
public class EmailService {

    private static final Pattern VERIFICATION_CODE = Pattern.compile("\\b\\d{6}\\b");
    private static final Pattern EMAIL_ADDRESS = Pattern.compile("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$");
    private static final int BULK_BCC_SIZE = 50;
    private static final Logger LOGGER = LoggerFactory.getLogger(EmailService.class);

    private final RestClient restClient;
    private final String apiKey;
    private final String appPublicUrl;
    private final String securityPublicUrl;

    public EmailService(
            @Value("${app.mail.base-url}") String mailServiceUrl,
            @Value("${app.mail.api-key}") String apiKey,
            @Value("${app.public-url:http://localhost:8080}") String appPublicUrl,
            @Value("${app.services.seguridad-url:http://localhost:8088}") String securityPublicUrl) {
        if (!StringUtils.hasText(apiKey)) {
            throw new IllegalArgumentException("MAIL_SERVICE_API_KEY debe tener un valor.");
        }
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(Duration.ofSeconds(3));
        requestFactory.setReadTimeout(Duration.ofSeconds(5));
        this.restClient = RestClient.builder()
                .requestInterceptor((request, body, execution) -> {
                    String correlationId = MDC.get("correlationId");
                    if (correlationId != null && !correlationId.isBlank()) {
                        request.getHeaders().set("X-Correlation-ID", correlationId);
                    }
                    return execution.execute(request, body);
                })
                .baseUrl(mailServiceUrl)
                .requestFactory(requestFactory)
                .build();
        this.apiKey = apiKey;
        this.appPublicUrl = appPublicUrl == null ? "http://localhost:8080" : appPublicUrl.replaceAll("/+$", "");
        this.securityPublicUrl = securityPublicUrl == null
                ? "http://localhost:8088" : securityPublicUrl.replaceAll("/+$", "");
    }

    public void enviarCodigoVerificacion(String correo, String nombre, String codigo) {
        enviar(correo, "Verifica tu cuenta Digitrans",
                "Hola " + nombre + ",\n\nTu código de verificación es: " + codigo
                        + "\n\nEste código vence en 10 minutos.");
    }

    public void enviarCodigoRecuperacion(String correo, String nombre, String codigo) {
        enviar(correo, "Recupera tu cuenta Digitrans",
                "Hola " + nombre + ",\n\nTu código para restablecer la contraseña es: " + codigo
                        + "\n\nEste código vence en 15 minutos. Si no solicitaste este cambio, ignora este mensaje.");
    }

    public void enviarCodigoCorreoRecuperacion(String correo, String nombre, String codigo) {
        enviar(correo, "Confirma tu correo de recuperación Digitrans",
                "Hola,\n\nEl usuario " + nombre + " solicitó usar este correo como correo de recuperación en Digitrans.\n\n"
                        + "Tu código de verificación es: " + codigo
                        + "\n\nEste código vence en 10 minutos. Si no reconoces esta solicitud, ignora este mensaje.");
    }

    public void enviarAvisoCorreoRecuperacionVinculado(String correoRecuperacion, String nombreUsuario) {
        enviar(correoRecuperacion, "Tu correo fue usado como recuperación en Digitrans",
                "Hola,\n\nEl usuario " + nombreUsuario
                        + " ha usado tu correo como correo de recuperación de su cuenta Digitrans.");
    }

    public void enviarSolicitudCorreoRecuperacion(
            String correoTitular, String nombreTitular, String nombreSolicitante, String codigo) {
        String link = securityPublicUrl + "/account/recovery-email";
        String text = "Hola " + nombreTitular + ",\n\n" + nombreSolicitante
                + " solicita usar este correo como dirección de recuperación de su cuenta Digitrans. "
                + "Si aceptas, quien controle este correo podrá recibir códigos para recuperar esa cuenta. "
                + "No apruebes la solicitud si no reconoces a la persona.\n\n"
                + "Código para aprobar la solicitud: " + codigo
                + "\nEste código vence en 10 minutos y solo debe ingresarse después de iniciar sesión en tu cuenta.\n\n"
                + "Inicia sesión con tu propia cuenta Digitrans y revisa la solicitud en el Centro de seguridad. "
                + "Si no quieres autorizarlo, puedes rechazarla o ignorar este mensaje.";
        EmailContent content = crearContenido("Solicitud de correo de recuperación Digitrans", text, link);
        try {
            restClient.post()
                    .uri("/api/emails")
                    .header("X-Mail-Service-Key", apiKey)
                    .body(new SendEmailRequest(List.of(correoTitular),
                            "Solicitud de correo de recuperación Digitrans", content.text(), content.html()))
                    .retrieve()
                    .toBodilessEntity();
        } catch (RestClientException exception) {
            throw new MailDeliveryException("No se pudo enviar la solicitud de consentimiento.", exception);
        }
    }

    public void enviarCodigoCambioPerfil(String correo, String nombre, String codigo) {
        enviar(correo, "Confirma los cambios de tu cuenta Digitrans",
                "Hola " + nombre + ",\n\nTu código para confirmar los cambios de tu cuenta es: " + codigo
                        + "\n\nEste código vence en 10 minutos.");
    }

    public void enviarAvisoCambioSitmModerador(
            String correo, String nombre, String sitmActual, String sitmSolicitado) {
        enviar(correo, "Solicitud de cambio de SITM no aplicada",
                "Hola " + nombre + ",\n\nRecibimos una solicitud para cambiar tu SITM de "
                        + sitmActual + " a " + sitmSolicitado + ".\n\nNo aplicamos el cambio porque tu cuenta "
                        + "es moderadora de " + sitmActual + " y tu SITM está vinculado a esa responsabilidad. "
                        + "Si necesitas cambiarlo, contacta al equipo de soporte para que revise y aplique "
                        + "la solicitud.\n\nTu asignación actual no ha cambiado.");
    }

    public void enviarNotificacionLogin(String correo, String nombre) {
        enviar(correo, "Nuevo inicio de sesión en Digitrans",
                "Hola " + nombre + ",\n\nSe inició una sesión en tu cuenta Digitrans. "
                        + "Si no fuiste tú, cambia tu contraseña cuanto antes.");
    }

    @org.springframework.scheduling.annotation.Async("emailNotificationExecutor")
    public void enviarAlertaSeguridad(String correo, String nombre, String accion) {
        enviar(correo, "Alerta de seguridad de tu cuenta Digitrans",
                "Hola " + nombre + ",\n\nSe realizó esta acción de seguridad en tu cuenta: " + accion
                        + "\n\nSi no reconoces esta actividad, inicia sesión, revisa tus sesiones activas y protege tu cuenta.");
    }

    public int enviarNotificacionMensajeAdministracion(List<String> destinatarios, String asunto, String cuerpo) {
        List<String> suppliedRecipients = destinatarios == null ? List.of() : destinatarios;
        int invalidRecipients = (int) suppliedRecipients.stream()
                .filter(email -> !StringUtils.hasText(email)
                        || !EMAIL_ADDRESS.matcher(email.trim()).matches())
                .count();
        List<String> validRecipients = suppliedRecipients.stream()
                .filter(StringUtils::hasText).map(String::trim)
                .filter(email -> EMAIL_ADDRESS.matcher(email).matches()).distinct().toList();
        if (suppliedRecipients.isEmpty()) return 0;

        String safeSubject = asunto == null ? "" : asunto.replaceAll("[\\r\\n]+", " ").trim();
        String messageBody = cuerpo == null ? "" : cuerpo;
        String emailSubject = "Te ha llegado un mensaje de la administración | " + safeSubject;
        String text = "Hola,\n\nTe ha llegado un mensaje de la administración de Digitrans.\n\n"
                + "Asunto: " + safeSubject + "\n\n"
                + "Mensaje:\n" + messageBody + "\n\n"
                + "Puedes abrir Comunicaciones en Digitrans para consultar este mensaje.";
        String accessUrl = appPublicUrl + "/servicios";
        text += "\n\nAbre Digitrans: " + accessUrl;
        EmailContent content = crearContenido("Mensaje de la administración", text, accessUrl);
        int failed = invalidRecipients;
        if (validRecipients.isEmpty()) return failed;

        for (int start = 0; start < validRecipients.size(); start += BULK_BCC_SIZE) {
            List<String> chunk = validRecipients.subList(start,
                    Math.min(start + BULK_BCC_SIZE, validRecipients.size()));
            try {
                restClient.post()
                        .uri("/api/emails/bulk")
                        .header("X-Mail-Service-Key", apiKey)
                        .body(new BulkEmailRequest(List.copyOf(chunk), emailSubject,
                                content.text(), content.html()))
                        .retrieve()
                        .toBodilessEntity();
            } catch (RestClientException exception) {
                failed += chunk.size();
                LOGGER.warn("Correo no pudo entregar el aviso administrativo a un lote de {} cuentas.",
                        chunk.size(), exception);
            }
        }
        return failed;
    }

    private void enviar(String destinatario, String asunto, String texto) {
        EmailContent content = crearContenido(asunto, texto);
        try {
            restClient.post()
                    .uri("/api/emails")
                    .header("X-Mail-Service-Key", apiKey)
                    .body(new SendEmailRequest(
                            List.of(destinatario), asunto, content.text(), content.html()))
                    .retrieve()
                    .toBodilessEntity();
        } catch (RestClientException exception) {
            throw new MailDeliveryException("No se pudo enviar el correo solicitado.", exception);
        }
    }

    static EmailContent crearContenido(String asunto, String texto) {
        return crearContenido(asunto, texto, null);
    }

    private static EmailContent crearContenido(String asunto, String texto, String actionUrl) {
        Matcher matcher = VERIFICATION_CODE.matcher(texto);
        StringBuilder contenidoHtml = new StringBuilder();
        int inicio = 0;
        while (matcher.find()) {
            contenidoHtml.append(escaparHtml(texto.substring(inicio, matcher.start())));
            contenidoHtml.append("<span style=\"display:inline-block;padding:8px 12px;border:1px solid #f4c27e;"
                    + "border-radius:8px;background:#fff8ed;color:#c66a0a;font-size:20px;font-weight:bold;"
                    + "letter-spacing:5px;\">")
                    .append(matcher.group())
                    .append("</span>");
            inicio = matcher.end();
        }
        contenidoHtml.append(escaparHtml(texto.substring(inicio)));
        String callToAction = StringUtils.hasText(actionUrl)
                ? """
                        <tr><td align="center" style="padding:0 32px 28px;">
                          <a href="%s" style="display:inline-block;padding:13px 22px;border-radius:10px;background:#f59a23;color:#172235;text-decoration:none;font-weight:bold;">Abrir Digitrans</a>
                        </td></tr>
                        """.formatted(escaparHtml(actionUrl))
                : "";
        String html = """
                <!doctype html>
                <html lang="es">
                <body style="margin:0;padding:32px 12px;background:#eef1f5;font-family:Arial,Helvetica,sans-serif;color:#172235;">
                  <table role="presentation" width="100%%" cellspacing="0" cellpadding="0" style="border-collapse:collapse;">
                    <tr><td align="center">
                      <table role="presentation" width="100%%" cellspacing="0" cellpadding="0" style="max-width:580px;border:1px solid #e3eaf0;border-radius:20px;background:#ffffff;overflow:hidden;">
                        <tr><td style="padding:25px 32px;background:#172235;border-bottom:4px solid #f59a23;color:#ffffff;">
                          <p style="margin:0;color:#f59a23;font-size:12px;font-weight:bold;letter-spacing:2px;">DIGITRANS</p>
                          <h1 style="margin:10px 0 0;font-size:22px;line-height:1.35;color:#ffffff;">%s</h1>
                        </td></tr>
                        <tr><td style="padding:30px 32px;font-size:15px;line-height:1.8;color:#455267;">
                          <div style="white-space:pre-line;overflow-wrap:anywhere;">%s</div>
                        </td></tr>
                        %s
                        <tr><td style="padding:16px 32px;border-top:1px solid #edf1f4;color:#8490a0;font-size:12px;line-height:1.5;">
                          Mensaje automático · Digitrans · Cartagena de Indias, Colombia
                        </td></tr>
                      </table>
                    </td></tr>
                  </table>
                </body>
                </html>
                """.formatted(escaparHtml(asunto), contenidoHtml, callToAction);
        return new EmailContent(texto, html);
    }

    private static String escaparHtml(String value) {
        return value.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#39;");
    }

    record EmailContent(String text, String html) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    private record SendEmailRequest(List<String> to, String subject, String text, String html) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    private record BulkEmailRequest(List<String> recipients, String subject, String text, String html) {
    }
}
