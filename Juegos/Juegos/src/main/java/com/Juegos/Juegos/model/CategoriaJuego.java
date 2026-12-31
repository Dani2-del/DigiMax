package com.Juegos.Juegos.model;

public enum CategoriaJuego {
    ACCION("Acción"),
    AVENTURA("Aventura"),
    RPG("RPG"),
    TERROR("Terror"),
    CARRERAS("Carreras"),
    DEPORTES("Deportes"),
    PLATAFORMAS("Plataformas"),
    SANDBOX("Sandbox"),
    ESTRATEGIA("Estrategia"),
    FAMILIAR("Familiar"),
    OTROS("Otros");

    private final String nombre;

    CategoriaJuego(String nombre) { this.nombre = nombre; }
    public String getNombre() { return nombre; }
}
