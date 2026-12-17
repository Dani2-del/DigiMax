package com.Streaming.Streaming.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.Locale;

import com.Streaming.Streaming.model.PlataformaStreaming;

/**
 * Genera, normaliza y calcula el hash de los códigos de activación.
 *
 * <p>Formato: {@code PREFIJO-XXXX-XXXX-XXXX-XXXX}. La parte aleatoria usa 16 símbolos de un
 * alfabeto de 32 caracteres sin ambigüedades (sin 0, 1, I ni O), es decir, 80 bits de
 * entropía. Con tanta entropía basta SHA-256 para guardar el código: aunque se filtrara la
 * base de datos, el hash no se puede invertir por fuerza bruta.
 */
public final class CodigoActivacion {

    static final String ALFABETO = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    static final int GRUPOS = 4;
    static final int LONGITUD_GRUPO = 4;
    static final int LONGITUD_PREFIJO = 4;
    static final int LONGITUD_NORMALIZADA = LONGITUD_PREFIJO + GRUPOS * LONGITUD_GRUPO;

    private CodigoActivacion() {
    }

    public static String generar(PlataformaStreaming plataforma, SecureRandom random) {
        StringBuilder codigo = new StringBuilder(plataforma.getPrefijo());
        for (int grupo = 0; grupo < GRUPOS; grupo++) {
            codigo.append('-');
            for (int i = 0; i < LONGITUD_GRUPO; i++) {
                codigo.append(ALFABETO.charAt(random.nextInt(ALFABETO.length())));
            }
        }
        return codigo.toString();
    }

    /** Pasa a mayúsculas y elimina espacios, guiones y cualquier símbolo no alfanumérico. */
    public static String normalizar(String entrada) {
        if (entrada == null) {
            return "";
        }
        StringBuilder limpio = new StringBuilder(entrada.length());
        for (char caracter : entrada.toUpperCase(Locale.ROOT).toCharArray()) {
            if ((caracter >= 'A' && caracter <= 'Z') || (caracter >= '0' && caracter <= '9')) {
                limpio.append(caracter);
            }
        }
        return limpio.toString();
    }

    /** Comprueba el formato de un código ya normalizado: prefijo conocido y alfabeto permitido. */
    public static boolean formatoValido(String normalizado) {
        if (normalizado == null || normalizado.length() != LONGITUD_NORMALIZADA) {
            return false;
        }
        if (PlataformaStreaming.porPrefijo(normalizado.substring(0, LONGITUD_PREFIJO)) == null) {
            return false;
        }
        for (int i = LONGITUD_PREFIJO; i < normalizado.length(); i++) {
            if (ALFABETO.indexOf(normalizado.charAt(i)) < 0) {
                return false;
            }
        }
        return true;
    }

    /** Hash SHA-256 en hexadecimal de un código normalizado. */
    public static String hash(String normalizado) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(normalizado.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 no está disponible en esta JVM.", exception);
        }
    }
}
