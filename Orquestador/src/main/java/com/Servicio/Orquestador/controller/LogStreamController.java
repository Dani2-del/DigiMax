package com.Servicio.Orquestador.controller;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;

import com.Servicio.Orquestador.config.ModulosConfig;
import com.Servicio.Orquestador.service.LogStreamService;

@RestController
@RequestMapping("/api/ui/modulos")
public class LogStreamController {

    private final ModulosConfig modules;
    private final LogStreamService logs;

    public LogStreamController(ModulosConfig modules, LogStreamService logs) {
        this.modules = modules;
        this.logs = logs;
    }

    @GetMapping("/{nombre}/logs")
    public ResponseEntity<LogStreamService.LogChunk> readLogs(
            @PathVariable("nombre") String nombre,
            @RequestParam(name = "offset", defaultValue = "0") long offset) {
        if (!modules.existe(nombre)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Modulo desconocido.");
        }
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(logs.readChunk(nombre, offset));
    }
}
