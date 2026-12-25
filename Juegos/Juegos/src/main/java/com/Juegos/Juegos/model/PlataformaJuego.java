package com.Juegos.Juegos.model;

public enum PlataformaJuego {
    STEAM("Steam", "STEAM", "#163b72"),
    EPIC("Epic Games", "EPIC", "#30343b"),
    PLAYSTATION("PlayStation", "PSN", "#0756a8"),
    XBOX("Xbox", "XBOX", "#107c10"),
    NINTENDO("Nintendo", "NINTENDO", "#e60012"),
    FORTNITE("Fortnite", "FORTNITE", "#6542d2"),
    ROBLOX("Roblox", "ROBLOX", "#252a34");

    private final String nombre;
    private final String codigo;
    private final String color;

    PlataformaJuego(String nombre, String codigo, String color) {
        this.nombre = nombre;
        this.codigo = codigo;
        this.color = color;
    }
    public String getNombre() { return nombre; }
    public String getCodigo() { return codigo; }
    public String getColor() { return color; }
}
