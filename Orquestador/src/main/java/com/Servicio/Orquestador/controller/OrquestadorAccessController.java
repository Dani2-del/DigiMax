package com.Servicio.Orquestador.controller;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

import com.Servicio.Orquestador.security.OrquestadorAccessFilter;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;

@Controller
public class OrquestadorAccessController {

    private final byte[] username;
    private final byte[] password;
    private final int maxAttempts;
    private final long lockDurationMs;
    private final boolean modoPruebas;
    private final ConcurrentHashMap<String, LoginAttempts> attemptsByAddress = new ConcurrentHashMap<>();

    public OrquestadorAccessController(
            @Value("${orquestador.auth.username:}") String username,
            @Value("${orquestador.auth.password:}") String password,
            @Value("${orquestador.auth.max-intentos:8}") int maxAttempts,
            @Value("${orquestador.auth.bloqueo-ms:900000}") long lockDurationMs,
            @Value("${orquestador.pruebas.enabled:false}") boolean modoPruebas) {
        this.username = username.getBytes(StandardCharsets.UTF_8);
        this.password = password.getBytes(StandardCharsets.UTF_8);
        this.maxAttempts = Math.max(1, maxAttempts);
        this.lockDurationMs = Math.max(60_000, lockDurationMs);
        this.modoPruebas = modoPruebas;
    }

    public record ModeResponse(boolean testMode) { }

    @GetMapping("/modo")
    @ResponseBody
    public ModeResponse mode() {
        return new ModeResponse(modoPruebas);
    }

    @GetMapping("/acceso")
    public String login() {
        return "redirect:/login.html";
    }

    @PostMapping("/acceso")
    public String authenticate(@RequestParam(name = "usuario", defaultValue = "") String suppliedUser,
            @RequestParam(name = "clave", defaultValue = "") String suppliedPassword,
            HttpServletRequest request) {
        String address = request.getRemoteAddr() == null ? "unknown" : request.getRemoteAddr();
        long now = System.currentTimeMillis();
        cleanExpiredAttempts(now);
        LoginAttempts attempts = attemptsByAddress.get(address);
        if (attempts == null && attemptsByAddress.size() >= 10_000) {
            return "redirect:/login.html?error=limit";
        }
        if (attempts != null && attempts.blockedUntil > now) {
            return "redirect:/login.html?error=limit";
        }

        boolean configured = username.length > 0 && password.length > 0;
        boolean validUser = configured && MessageDigest.isEqual(username,
                suppliedUser.getBytes(StandardCharsets.UTF_8));
        boolean validPassword = configured && MessageDigest.isEqual(password,
                suppliedPassword.getBytes(StandardCharsets.UTF_8));
        if (!validUser || !validPassword) {
            LoginAttempts current = attemptsByAddress.computeIfAbsent(address, ignored -> new LoginAttempts());
            synchronized (current) {
                current.failures++;
                current.updatedAt = now;
                if (current.failures >= maxAttempts) {
                    current.blockedUntil = now + lockDurationMs;
                }
            }
            return "redirect:/login.html?error=1";
        }

        attemptsByAddress.remove(address);
        HttpSession session = request.getSession(true);
        request.changeSessionId();
        session.setAttribute(OrquestadorAccessFilter.SESSION_ATTRIBUTE, Boolean.TRUE);
        return "redirect:/";
    }

    @PostMapping("/salir")
    public String logout(HttpSession session) {
        session.invalidate();
        return "redirect:/login.html?salio=1";
    }

    private void cleanExpiredAttempts(long now) {
        attemptsByAddress.entrySet().removeIf(entry -> entry.getValue().updatedAt + lockDurationMs <= now);
    }

    private static final class LoginAttempts {
        private int failures;
        private long blockedUntil;
        private long updatedAt;
    }
}
