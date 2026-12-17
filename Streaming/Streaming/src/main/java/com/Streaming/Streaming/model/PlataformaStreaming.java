package com.Streaming.Streaming.model;

/**
 * Plataformas que se pueden adquirir en Digitrans. El prefijo de cuatro letras
 * encabeza el código de activación (por ejemplo, {@code NFLX-7K3Q-9XPD-M2WA-H8TC}).
 */
public enum PlataformaStreaming {

    NETFLIX("Netflix", "NFLX", "Video", "#e50914"),
    AMAZON_PRIME("Amazon Prime Video", "APRM", "Video", "#00a8e1"),
    DISNEY_PLUS("Disney+", "DSNY", "Video", "#113ccf"),
    HBO_MAX("HBO Max", "HBOM", "Video", "#6b2fd6"),
    PARAMOUNT_PLUS("Paramount+", "PRMT", "Video", "#0064ff"),
    CRUNCHYROLL("Crunchyroll", "CRUN", "Anime", "#f47521"),
    YOUTUBE_PREMIUM("YouTube Premium", "YTPR", "Video y música", "#ff0033"),
    SPOTIFY("Spotify", "SPTF", "Música", "#1db954");

    private final String nombre;
    private final String prefijo;
    private final String tipo;
    private final String color;

    PlataformaStreaming(String nombre, String prefijo, String tipo, String color) {
        this.nombre = nombre;
        this.prefijo = prefijo;
        this.tipo = tipo;
        this.color = color;
    }

    public String getNombre() {
        return nombre;
    }

    public String getPrefijo() {
        return prefijo;
    }

    public String getTipo() {
        return tipo;
    }

    public String getColor() {
        return color;
    }

    /** Devuelve la plataforma cuyo prefijo coincide, o {@code null} si no existe. */
    public static PlataformaStreaming porPrefijo(String prefijo) {
        if (prefijo == null) {
            return null;
        }
        for (PlataformaStreaming plataforma : values()) {
            if (plataforma.prefijo.equals(prefijo)) {
                return plataforma;
            }
        }
        return null;
    }
}
