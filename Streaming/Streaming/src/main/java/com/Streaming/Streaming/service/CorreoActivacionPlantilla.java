package com.Streaming.Streaming.service;

import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.Locale;

/**
 * Construye el correo que recibe la persona cuando su compra queda pagada: incluye el código
 * para activar el servicio. Todo valor dinámico se escapa antes de entrar al HTML.
 */
public final class CorreoActivacionPlantilla {

    /** Contenido listo para enviarse a Correo. */
    public record Contenido(String asunto, String texto, String html) {
    }

    private CorreoActivacionPlantilla() {
    }

    public static Contenido crear(
            String nombreCliente,
            String plataforma,
            String plan,
            BigDecimal monto,
            int duracionDias,
            String operacionId,
            String codigo,
            String urlActivacion) {
        String saludo = nombreCliente == null || nombreCliente.isBlank()
                ? "Hola" : "Hola " + unaLinea(nombreCliente);
        String servicio = unaLinea(plataforma);
        String nombrePlan = unaLinea(plan);
        String valor = formatearPesos(monto);
        String asunto = "Tu código de activación de " + servicio + " · Digitrans";
        boolean enlaceSeguro = urlActivacion != null
                && (urlActivacion.startsWith("http://") || urlActivacion.startsWith("https://"));

        StringBuilder texto = new StringBuilder();
        texto.append(saludo).append(",\n\n")
                .append("Tu compra de ").append(servicio).append(" (plan ").append(nombrePlan)
                .append(") por ").append(valor).append(" fue pagada con éxito.\n\n")
                .append("Tu código de activación es: ").append(codigo).append("\n\n")
                .append("Para activarlo, entra a Digitrans > Streaming > Activar servicio")
                .append(" con la misma cuenta con la que compraste e ingresa el código.");
        if (enlaceSeguro) {
            texto.append("\nEnlace directo: ").append(urlActivacion);
        }
        texto.append("\n\nDuración: ").append(duracionDias).append(" días desde la activación.\n")
                .append("Referencia de la compra: ").append(unaLinea(operacionId)).append("\n\n")
                .append("El código solo funciona una vez y únicamente en tu cuenta de Digitrans. ")
                .append("No lo compartas con nadie. Si recibes varios correos, usa siempre el más reciente.\n")
                .append("Digitrans es un proyecto académico: la activación ocurre dentro de Digitrans ")
                .append("y no vincula una cuenta real de ").append(servicio).append(".");

        String boton = enlaceSeguro
                ? """
                  <p style="margin:24px 0 0;text-align:center;">
                    <a href="%s" style="display:inline-block;padding:13px 26px;border-radius:12px;background:#2563eb;color:#ffffff;font-weight:bold;font-size:15px;text-decoration:none;">Activar mi servicio</a>
                  </p>
                  """.formatted(escaparHtml(urlActivacion))
                : "";

        String html = """
                <!doctype html>
                <html lang="es">
                <body style="margin:0;padding:32px 12px;background:#eef1f5;font-family:Arial,Helvetica,sans-serif;color:#172235;">
                  <div style="max-width:560px;margin:0 auto;background:#ffffff;border:1px solid #e3eaf0;border-radius:20px;overflow:hidden;">
                    <div style="padding:25px 32px;background:#172235;color:#ffffff;">
                      <p style="margin:0;color:#60a5fa;font-size:12px;font-weight:bold;letter-spacing:2px;">DIGITRANS · STREAMING</p>
                      <h1 style="margin:10px 0 0;font-size:23px;line-height:1.3;">Tu compra está lista</h1>
                    </div>
                    <div style="padding:30px 32px;">
                      <p style="margin:0 0 18px;font-size:16px;line-height:1.6;">%s,</p>
                      <p style="margin:0 0 22px;font-size:15px;line-height:1.6;color:#536174;">
                        Pagamos con éxito tu compra de <strong style="color:#172235;">%s</strong>
                        (plan %s) por <strong style="color:#172235;">%s</strong>. Este es tu código de activación:
                      </p>
                      <div style="padding:19px 12px;border:1px solid #bfdbfe;border-radius:14px;background:#eff6ff;text-align:center;">
                        <span style="color:#1d4ed8;font-family:'Courier New',Courier,monospace;font-size:24px;font-weight:bold;letter-spacing:3px;">%s</span>
                      </div>
                      %s
                      <p style="margin:22px 0 0;font-size:14px;line-height:1.6;color:#536174;">
                        Entra a <strong>Digitrans &gt; Streaming &gt; Activar servicio</strong> con la misma cuenta con la que compraste
                        e ingresa el código. Quedará activo por <strong>%d días</strong>.
                      </p>
                      <div style="margin-top:22px;padding:14px 16px;border-left:3px solid #2563eb;border-radius:8px;background:#f4f6f8;color:#455267;font-size:13px;line-height:1.5;">
                        El código sirve una sola vez y solo en tu cuenta. No lo compartas con nadie.
                        Si recibes varios correos, usa siempre el más reciente.
                      </div>
                    </div>
                    <div style="padding:16px 32px;border-top:1px solid #edf1f4;color:#8490a0;font-size:12px;line-height:1.5;">
                      Referencia de la compra: %s<br>
                      Proyecto académico Digitrans: la activación ocurre dentro de Digitrans y no vincula una cuenta real de %s.
                    </div>
                  </div>
                </body>
                </html>
                """.formatted(
                escaparHtml(saludo),
                escaparHtml(servicio),
                escaparHtml(nombrePlan),
                escaparHtml(valor),
                escaparHtml(codigo),
                boton,
                duracionDias,
                escaparHtml(unaLinea(operacionId)),
                escaparHtml(servicio));

        return new Contenido(asunto, texto.toString(), html);
    }

    /** Formatea pesos colombianos con punto como separador de miles: {@code COP $29.900}. */
    public static String formatearPesos(BigDecimal monto) {
        if (monto == null) {
            return "COP $0";
        }
        DecimalFormatSymbols simbolos = new DecimalFormatSymbols(Locale.ROOT);
        simbolos.setGroupingSeparator('.');
        simbolos.setDecimalSeparator(',');
        return "COP $" + new DecimalFormat("#,##0", simbolos).format(monto);
    }

    /** Evita saltos de línea (inyección de cabeceras en el asunto) y espacios sobrantes. */
    static String unaLinea(String valor) {
        return valor == null ? "" : valor.replaceAll("[\\r\\n]+", " ").trim();
    }

    static String escaparHtml(String valor) {
        return valor.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#39;");
    }
}
