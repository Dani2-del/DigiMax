package com.Servicio.Acceso.security;

import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Service;

/** Short per-address/account lockout to slow password guessing without permanently locking accounts. */
@Service
public class LoginAttemptService {

    private static final int MAX_FAILURES = 5;
    private static final long WINDOW_MS = Duration.ofMinutes(15).toMillis();
    private static final int MAX_TRACKED_KEYS = 20_000;
    private final ConcurrentHashMap<String, Attempt> attempts = new ConcurrentHashMap<>();

    public boolean canTrack(String key, long now) {
        prune(now);
        return attempts.containsKey(key) || attempts.size() < MAX_TRACKED_KEYS;
    }

    public boolean isBlocked(String key, long now) {
        Attempt current = attempts.get(key);
        if (current == null) return false;
        synchronized (current) {
            if (now >= current.expiresAt) {
                attempts.remove(key, current);
                return false;
            }
            return current.failures >= MAX_FAILURES;
        }
    }

    public void recordFailure(String key, long now) {
        prune(now);
        if (!attempts.containsKey(key) && attempts.size() >= MAX_TRACKED_KEYS) return;
        Attempt current = attempts.computeIfAbsent(key, ignored -> new Attempt());
        synchronized (current) {
            if (now >= current.expiresAt) current.failures = 0;
            current.failures++;
            current.expiresAt = now + WINDOW_MS;
        }
    }

    public void recordSuccess(String key) {
        attempts.remove(key);
    }

    private void prune(long now) {
        attempts.entrySet().removeIf(entry -> entry.getValue().expiresAt <= now);
    }

    private static final class Attempt {
        private int failures;
        private volatile long expiresAt;
    }
}
