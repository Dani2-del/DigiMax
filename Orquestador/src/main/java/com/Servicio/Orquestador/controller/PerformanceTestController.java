package com.Servicio.Orquestador.controller;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;

import com.Servicio.Orquestador.service.PerformanceTestService;
import com.Servicio.Orquestador.service.PerformanceTestService.Readiness;
import com.Servicio.Orquestador.service.PerformanceTestService.RunRequest;
import com.Servicio.Orquestador.service.PerformanceTestService.RunStatus;

@RestController
@RequestMapping("/api/ui/pruebas")
public class PerformanceTestController {

    private final PerformanceTestService tests;

    public PerformanceTestController(PerformanceTestService tests) {
        this.tests = tests;
    }

    @GetMapping("/estado")
    public ResponseEntity<Readiness> readiness() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(tests.readiness());
    }

    @GetMapping("/ejecucion")
    public ResponseEntity<RunStatus> status() {
        RunStatus status = tests.status();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(status);
    }

    @PostMapping("/ejecutar")
    public ResponseEntity<RunStatus> start(
            @RequestHeader(value = "Origin", required = false) String origin,
            @RequestHeader(value = "Sec-Fetch-Site", required = false) String fetchSite,
            @RequestBody RunRequest request) {
        validateLocalOrigin(origin, fetchSite);
        return ResponseEntity.accepted().cacheControl(CacheControl.noStore()).body(tests.start(request));
    }

    @PostMapping("/detener-entorno")
    public ResponseEntity<Void> stopEnvironment(
            @RequestHeader(value = "Origin", required = false) String origin,
            @RequestHeader(value = "Sec-Fetch-Site", required = false) String fetchSite) {
        validateLocalOrigin(origin, fetchSite);
        tests.stopManagedEnvironment();
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    private static void validateLocalOrigin(String origin, String fetchSite) {
        boolean allowedOrigin = "http://localhost:8087".equals(origin)
                || "http://127.0.0.1:8087".equals(origin);
        if (!allowedOrigin || (fetchSite != null && !"same-origin".equals(fetchSite))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Solicitud local no valida.");
        }
    }
}
