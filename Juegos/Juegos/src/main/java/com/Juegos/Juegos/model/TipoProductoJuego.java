package com.Juegos.Juegos.model;

public enum TipoProductoJuego {
    JUEGO_DIGITAL("Juegos digitales", "Explora títulos populares para PC"),
    TARJETA_REGALO("Tarjetas de regalo", "Saldo digital para tus plataformas"),
    MONEDA_VIRTUAL("Monedas virtuales", "Pavos y Robux para la demostración");

    private final String nombre;
    private final String descripcion;
    TipoProductoJuego(String nombre, String descripcion) {
        this.nombre = nombre;
        this.descripcion = descripcion;
    }
    public String getNombre() { return nombre; }
    public String getDescripcion() { return descripcion; }
}
