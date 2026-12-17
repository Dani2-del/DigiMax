package com.Streaming.Streaming.service;

import java.math.BigDecimal;
import java.util.List;

import com.Streaming.Streaming.model.PlataformaStreaming;

/**
 * Catálogo inicial de planes con precios en pesos colombianos (COP, IVA incluido), mensuales
 * o anuales. Las plataformas cambian sus precios con frecuencia, por lo que este catálogo solo
 * siembra la base de datos: después, un administrador ajusta los precios desde {@code /admin}
 * sin tocar el código. Los planes de estudiantes requieren que el comprador confirme que la
 * plataforma ya verificó su condición.
 */
public final class CatalogoPorDefecto {

    static final int MES = 30;
    static final int ANIO = 365;

    /** Definición de un plan antes de guardarse. El {@code id} es estable para no duplicar. */
    public record PlanDefinicion(
            String id,
            PlataformaStreaming plataforma,
            String nombre,
            String descripcion,
            List<String> caracteristicas,
            BigDecimal precio,
            int duracionDias,
            boolean requiereVerificacion) {
    }

    private CatalogoPorDefecto() {
    }

    public static List<PlanDefinicion> planes() {
        return List.of(
                // ---- Netflix
                plan(PlataformaStreaming.NETFLIX, "BASICO", "Básico", 18_900, MES, false,
                        "HD (720p) en 1 dispositivo a la vez.",
                        "Resolución HD (720p)", "1 dispositivo simultáneo",
                        "Descargas en 1 dispositivo", "Sin anuncios"),
                plan(PlataformaStreaming.NETFLIX, "ESTANDAR", "Estándar", 29_900, MES, false,
                        "Full HD (1080p) en 2 dispositivos a la vez.",
                        "Resolución Full HD (1080p)", "2 dispositivos simultáneos",
                        "Descargas en 2 dispositivos", "Sin anuncios",
                        "Permite 1 miembro extra ($9.900/mes)"),
                plan(PlataformaStreaming.NETFLIX, "PREMIUM", "Premium", 44_900, MES, false,
                        "4K Ultra HD con HDR y audio espacial en 4 dispositivos.",
                        "4K Ultra HD + HDR y audio espacial", "4 dispositivos simultáneos",
                        "Descargas en 6 dispositivos", "Sin anuncios",
                        "Permite hasta 2 miembros extra ($9.900/mes c/u)"),

                // ---- Amazon Prime
                plan(PlataformaStreaming.AMAZON_PRIME, "MENSUAL", "Prime mensual", 24_900, MES, false,
                        "Prime Video en 4K y beneficios Prime, pagados cada mes.",
                        "Hasta 4K UHD + HDR", "3 dispositivos simultáneos", "Descargas offline",
                        "Envíos gratis desde EE. UU.", "Amazon Music Prime, Prime Gaming y Prime Reading"),
                plan(PlataformaStreaming.AMAZON_PRIME, "ANUAL", "Prime anual", 165_600, ANIO, false,
                        "Prime Video en 4K y beneficios Prime, pagados una vez al año.",
                        "Hasta 4K UHD + HDR", "3 dispositivos simultáneos", "Descargas offline",
                        "Envíos gratis desde EE. UU.", "Amazon Music Prime, Prime Gaming y Prime Reading"),

                // ---- Disney+
                plan(PlataformaStreaming.DISNEY_PLUS, "ESTANDAR_ANUNCIOS", "Estándar con anuncios", 25_900, MES, false,
                        "Full HD (1080p) en 2 dispositivos, con anuncios.",
                        "Resolución 1080p", "2 dispositivos simultáneos", "Con anuncios", "Sin descargas offline"),
                plan(PlataformaStreaming.DISNEY_PLUS, "ESTANDAR", "Estándar", 36_900, MES, false,
                        "Full HD (1080p) en 2 dispositivos, sin anuncios.",
                        "Resolución 1080p", "2 dispositivos simultáneos", "Sin anuncios",
                        "Descargas en hasta 10 dispositivos"),
                plan(PlataformaStreaming.DISNEY_PLUS, "ESTANDAR_ANUAL", "Estándar anual", 309_900, ANIO, false,
                        "Full HD (1080p) en 2 dispositivos, sin anuncios, pagado una vez al año.",
                        "Resolución 1080p", "2 dispositivos simultáneos", "Sin anuncios",
                        "Descargas en hasta 10 dispositivos"),
                plan(PlataformaStreaming.DISNEY_PLUS, "PREMIUM", "Premium", 54_900, MES, false,
                        "4K UHD con Dolby Atmos en 4 dispositivos, con ESPN.",
                        "4K UHD + Dolby Atmos", "4 dispositivos simultáneos", "Sin anuncios",
                        "Descargas en hasta 10 dispositivos", "Acceso completo a canales y eventos en vivo de ESPN"),
                plan(PlataformaStreaming.DISNEY_PLUS, "PREMIUM_ANUAL", "Premium anual", 459_900, ANIO, false,
                        "4K UHD con Dolby Atmos en 4 dispositivos, con ESPN, pagado una vez al año.",
                        "4K UHD + Dolby Atmos", "4 dispositivos simultáneos", "Sin anuncios",
                        "Descargas en hasta 10 dispositivos", "Acceso completo a canales y eventos en vivo de ESPN"),

                // ---- HBO Max
                plan(PlataformaStreaming.HBO_MAX, "BASICO_ANUNCIOS", "Básico con anuncios", 22_900, MES, false,
                        "Full HD (1080p) en 2 dispositivos, con anuncios.",
                        "Resolución Full HD (1080p)", "2 dispositivos simultáneos", "Con anuncios",
                        "Sin descargas offline"),
                plan(PlataformaStreaming.HBO_MAX, "ESTANDAR", "Estándar", 29_900, MES, false,
                        "Full HD (1080p) en 2 dispositivos, sin anuncios.",
                        "Resolución Full HD (1080p)", "2 dispositivos simultáneos", "Sin anuncios",
                        "Hasta 30 descargas offline"),
                plan(PlataformaStreaming.HBO_MAX, "PLATINO", "Platino", 40_900, MES, false,
                        "4K Ultra HD con Dolby Atmos en 4 dispositivos, sin anuncios.",
                        "4K Ultra HD + Dolby Atmos", "4 dispositivos simultáneos", "Sin anuncios",
                        "Hasta 100 descargas offline"),

                // ---- Paramount+
                plan(PlataformaStreaming.PARAMOUNT_PLUS, "ESTANDAR", "Estándar", 23_500, MES, false,
                        "Full HD (1080p) en 2 dispositivos, sin anuncios.",
                        "Resolución Full HD (1080p)", "2 dispositivos simultáneos", "Sin anuncios",
                        "Descargas offline"),
                plan(PlataformaStreaming.PARAMOUNT_PLUS, "ESTANDAR_ANUAL", "Estándar anual", 204_900, ANIO, false,
                        "Full HD (1080p) en 2 dispositivos, sin anuncios, pagado una vez al año.",
                        "Resolución Full HD (1080p)", "2 dispositivos simultáneos", "Sin anuncios",
                        "Descargas offline"),
                plan(PlataformaStreaming.PARAMOUNT_PLUS, "PREMIUM", "Premium", 31_000, MES, false,
                        "4K UHD con Dolby Vision y Dolby Atmos en 4 dispositivos.",
                        "4K UHD + Dolby Vision y Dolby Atmos", "4 dispositivos simultáneos", "Sin anuncios",
                        "Descargas offline"),
                plan(PlataformaStreaming.PARAMOUNT_PLUS, "PREMIUM_ANUAL", "Premium anual", 274_900, ANIO, false,
                        "4K UHD con Dolby Vision y Dolby Atmos en 4 dispositivos, pagado una vez al año.",
                        "4K UHD + Dolby Vision y Dolby Atmos", "4 dispositivos simultáneos", "Sin anuncios",
                        "Descargas offline"),

                // ---- Crunchyroll
                plan(PlataformaStreaming.CRUNCHYROLL, "FAN", "Fan", 16_900, MES, false,
                        "Todo el catálogo de anime sin anuncios en 1 dispositivo.",
                        "Catálogo completo sin anuncios", "Simulcast 1 hora después de Japón",
                        "1 dispositivo simultáneo", "Sin descargas offline"),
                plan(PlataformaStreaming.CRUNCHYROLL, "MEGA_FAN", "Mega Fan", 19_900, MES, false,
                        "Catálogo completo sin anuncios en 4 dispositivos, con descargas.",
                        "Catálogo completo sin anuncios", "Simulcast 1 hora después de Japón",
                        "4 dispositivos simultáneos", "Descargas offline", "Acceso a Crunchyroll Game Vault"),

                // ---- YouTube Premium
                plan(PlataformaStreaming.YOUTUBE_PREMIUM, "LITE", "Premium Lite", 12_500, MES, false,
                        "Sin anuncios en la mayoría de videos; sin YouTube Music.",
                        "Sin anuncios en la mayoría de videos estándar (mantiene anuncios en música y Shorts)",
                        "Sin descargas", "Sin reproducción en segundo plano", "No incluye YouTube Music"),
                plan(PlataformaStreaming.YOUTUBE_PREMIUM, "INDIVIDUAL", "Individual", 22_900, MES, false,
                        "Sin anuncios en YouTube y YouTube Music, para 1 cuenta.",
                        "Sin anuncios en YouTube y YouTube Music", "Reproducción en segundo plano",
                        "Descargas offline", "1 cuenta"),
                plan(PlataformaStreaming.YOUTUBE_PREMIUM, "FAMILIAR", "Familiar", 33_900, MES, false,
                        "Sin anuncios en YouTube y YouTube Music, hasta 6 cuentas.",
                        "Sin anuncios en YouTube y YouTube Music", "Reproducción en segundo plano",
                        "Descargas offline", "Hasta 6 cuentas del mismo hogar"),
                plan(PlataformaStreaming.YOUTUBE_PREMIUM, "ESTUDIANTES", "Estudiantes", 11_900, MES, true,
                        "Sin anuncios en YouTube y YouTube Music, para 1 estudiante.",
                        "Sin anuncios en YouTube y YouTube Music", "Reproducción en segundo plano",
                        "Descargas offline", "1 cuenta", "Requiere verificación de estudiante (SheerID)"),

                // ---- Spotify
                plan(PlataformaStreaming.SPOTIFY, "INDIVIDUAL", "Premium Individual", 18_500, MES, false,
                        "Música sin anuncios en 1 cuenta, con AI DJ.",
                        "Audio hasta 320 kbps", "Sin anuncios", "Descargas offline", "AI DJ", "1 cuenta"),
                plan(PlataformaStreaming.SPOTIFY, "DUO", "Premium Duo", 24_500, MES, false,
                        "Música sin anuncios para 2 cuentas del mismo hogar.",
                        "Audio hasta 320 kbps", "Sin anuncios", "Descargas offline",
                        "2 cuentas independientes en el mismo hogar"),
                plan(PlataformaStreaming.SPOTIFY, "FAMILIAR", "Premium Familiar", 30_500, MES, false,
                        "Música sin anuncios para hasta 6 cuentas, con control parental.",
                        "Audio hasta 320 kbps", "Sin anuncios", "Descargas offline",
                        "Hasta 6 cuentas en el mismo hogar", "Control parental"),
                plan(PlataformaStreaming.SPOTIFY, "ESTUDIANTES", "Premium Estudiantes", 10_100, MES, true,
                        "Música sin anuncios en 1 cuenta para estudiantes.",
                        "Audio hasta 320 kbps", "Sin anuncios", "Descargas offline", "1 cuenta",
                        "Requiere verificación de estudiante (SheerID)"));
    }

    private static PlanDefinicion plan(
            PlataformaStreaming plataforma, String clave, String nombre, long precioCop, int duracionDias,
            boolean requiereVerificacion, String descripcion, String... caracteristicas) {
        return new PlanDefinicion(
                plataforma.name() + "-" + clave,
                plataforma,
                nombre,
                descripcion,
                List.of(caracteristicas),
                BigDecimal.valueOf(precioCop).setScale(2),
                duracionDias,
                requiereVerificacion);
    }
}
