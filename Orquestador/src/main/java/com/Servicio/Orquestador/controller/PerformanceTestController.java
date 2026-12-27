package com.Servicio.Orquestador.controller;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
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

    public record PrepareRequest(String module) { }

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

    @PostMapping("/preparar-transporte")
    public ResponseEntity<Void> prepareTransportEnvironment(
            @RequestHeader(value = "Origin", required = false) String origin,
            @RequestHeader(value = "Sec-Fetch-Site", required = false) String fetchSite) {
        validateLocalOrigin(origin, fetchSite);
        tests.prepareTransportEnvironment();
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    @PostMapping("/preparar")
    public ResponseEntity<Void> prepare(
            @RequestHeader(value = "Origin", required = false) String origin,
            @RequestHeader(value = "Sec-Fetch-Site", required = false) String fetchSite,
            @RequestBody PrepareRequest request) {
        validateLocalOrigin(origin, fetchSite);
        tests.prepareEnvironment(request == null ? null : request.module());
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    @GetMapping(value = "/logs/{component}", produces = "text/plain;charset=UTF-8")
    public ResponseEntity<String> startupLog(@org.springframework.web.bind.annotation.PathVariable String component) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(tests.startupLog(component));
    }

    @GetMapping(value = "/logs/dependencias", produces = "text/plain;charset=UTF-8")
    public ResponseEntity<String> dependencyLogs(@RequestParam java.util.List<String> components) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(tests.dependencyLogs(components));
    }

    @GetMapping(value = "/logs/ejecucion", produces = "text/plain;charset=UTF-8")
    public ResponseEntity<String> executionDependencyLogs(@RequestParam String runId,
            @RequestParam java.util.List<String> components) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(tests.executionDependencyLogs(runId, components));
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
