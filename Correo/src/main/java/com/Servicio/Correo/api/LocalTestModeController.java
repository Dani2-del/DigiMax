package com.Servicio.Correo.api;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Exists only in the local loadtest profile, which binds Correo to loopback and Mailpit. */
@RestController
@ConditionalOnProperty(name = "app.mail.test-mode", havingValue = "true")
public class LocalTestModeController {

    @GetMapping("/api/internal/test-mode")
    public TestMode status() {
        return new TestMode("loadtest", true);
    }

    public record TestMode(String profile, boolean localMailSink) { }
}
