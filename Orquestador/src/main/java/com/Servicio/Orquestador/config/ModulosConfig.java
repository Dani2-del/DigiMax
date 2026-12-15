package com.Servicio.Orquestador.config;

import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class ModulosConfig {

    public record ModuloConfig(String nombre, String directorio, String comando, int puerto) {}

    // El orden respeta los servicios base y las dependencias de pagos, billetera y lector.
    private final List<ModuloConfig> modulos = List.of(
            new ModuloConfig("Acceso",        "Acceso",        ".\\gradlew.bat --no-daemon bootRun", 8080),
            new ModuloConfig("Correo",        "Correo",        ".\\gradlew.bat --no-daemon bootRun", 8084),
            new ModuloConfig("Pagos",         "Pagos",         ".\\gradlew.bat --no-daemon bootRun", 8085),
            new ModuloConfig("Transporte",    "Transporte",    ".\\gradlew.bat --no-daemon bootRun",         8081),
            new ModuloConfig("Billetera",     "Billetera",     ".\\gradlew.bat --no-daemon bootRun", 8082),
            new ModuloConfig("RecargasMovil", "RecargasMovil", ".\\gradlew.bat --no-daemon bootRun", 8083),
            new ModuloConfig("Lector",        "Lector",        ".\\gradlew.bat --no-daemon bootRun", 8086),
            new ModuloConfig("Seguridad",     "Seguridad/seguridad", ".\\gradlew.bat --no-daemon bootRun", 8088),
            new ModuloConfig("Comunicaciones", "Comunicaciones", ".\\gradlew.bat --no-daemon bootRun", 8089),
            new ModuloConfig("Transferencia",  "Transferencia/Transferencia", ".\\gradlew.bat --no-daemon bootRun", 8090),
            new ModuloConfig("Streaming",      "Streaming/Streaming",         ".\\gradlew.bat --no-daemon bootRun", 8091),
            new ModuloConfig("Juegos",          "Juegos/Juegos",               ".\\gradlew.bat --no-daemon bootRun", 8092)
    );

    public List<ModuloConfig> todos() {
        return modulos;
    }

    public boolean existe(String nombre) {
        return modulos.stream().anyMatch(m -> m.nombre().equals(nombre));
    }
}
