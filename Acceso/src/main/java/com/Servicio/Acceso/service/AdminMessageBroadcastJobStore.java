package com.Servicio.Acceso.service;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Component;

@Component
public class AdminMessageBroadcastJobStore {

    private final Map<String, Job> jobs = new ConcurrentHashMap<>();

    public Job create(String owner, long total) {
        String id = UUID.randomUUID().toString();
        Instant now = Instant.now();
        Instant expiration = now.minusSeconds(7_200);
        jobs.entrySet().removeIf(entry -> entry.getValue().createdAt().isBefore(expiration)
                && !"RUNNING".equals(entry.getValue().state()));
        Job job = new Job(id, owner, total, 0, 0, 0, 0, total == 0 ? "COMPLETED" : "RUNNING",
                total == 0 ? "No hay cuentas activas para notificar." : "Preparando el envío.", now);
        jobs.put(id, job);
        return job;
    }

    public void update(String id, long processed, long sent, long failed, long emailFailed,
            String state, String detail) {
        jobs.computeIfPresent(id, (key, current) -> new Job(current.id(), current.owner(), current.total(),
                processed, sent, failed, emailFailed, state, detail, current.createdAt()));
    }

    public Job findOwned(String id, String owner) {
        Job job = jobs.get(id);
        return job != null && job.owner().equals(owner) ? job : null;
    }

    public record Job(String id, String owner, long total, long processed, long sent, long failed, long emailFailed,
            String state, String detail, Instant createdAt) {
        public int progress() {
            if (total == 0 || "COMPLETED".equals(state) || "COMPLETED_WITH_ERRORS".equals(state)) return 100;
            return (int) Math.min(99, processed * 100 / total);
        }
    }
}
