package com.Servicio.Acceso.service;

import java.time.Instant;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoOperations;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;

import com.Servicio.Acceso.model.SecurityActivityEvent;
import com.Servicio.Acceso.model.Usuario;
import com.Servicio.Acceso.repository.UsuarioRepository;

@Component
public class LoginEmailOutboxWorker {

    private static final Logger LOGGER = LoggerFactory.getLogger(LoginEmailOutboxWorker.class);
    private static final String PENDING = "PENDING";
    private static final String SENDING = "SENDING";
    private static final String SENT = "SENT";
    private static final String FAILED = "FAILED";
    private static final int MAX_DISPATCH_PER_POLL = 8;
    private static final long MAX_BACKOFF_SECONDS = 3600;

    private final MongoOperations mongo;
    private final UsuarioRepository users;
    private final EmailService emailService;
    private final ThreadPoolTaskExecutor executor;
    private final long leaseSeconds;
    private final int maxAttempts;

    public LoginEmailOutboxWorker(
            MongoOperations mongo,
            UsuarioRepository users,
            EmailService emailService,
            @Qualifier("loginEmailOutboxExecutor") ThreadPoolTaskExecutor executor,
            @Value("${app.email-outbox.lease-seconds:120}") long leaseSeconds,
            @Value("${app.email-outbox.max-attempts:8}") int maxAttempts) {
        this.mongo = mongo;
        this.users = users;
        this.emailService = emailService;
        this.executor = executor;
        this.leaseSeconds = Math.max(30, leaseSeconds);
        this.maxAttempts = Math.max(1, maxAttempts);
    }

    @Scheduled(fixedDelayString = "${app.email-outbox.poll-interval-ms:250}")
    public void dispatchPendingNotices() {
        for (int dispatched = 0; dispatched < MAX_DISPATCH_PER_POLL; dispatched++) {
            SecurityActivityEvent claimed = claimNext();
            if (claimed == null) {
                return;
            }
            try {
                executor.execute(() -> deliver(claimed));
            } catch (TaskRejectedException exception) {
                releaseClaim(claimed);
                return;
            }
        }
    }

    private SecurityActivityEvent claimNext() {
        Instant now = Instant.now();
        Criteria readyPending = new Criteria().andOperator(
                Criteria.where("emailNotificationStatus").is(PENDING),
                Criteria.where("emailNotificationNextAttemptAt").lte(now));
        Criteria expiredLease = new Criteria().andOperator(
                Criteria.where("emailNotificationStatus").is(SENDING),
                Criteria.where("emailNotificationLeaseUntil").lte(now));
        Query query = Query.query(new Criteria().orOperator(readyPending, expiredLease))
                .with(Sort.by(Sort.Direction.ASC,
                        "emailNotificationNextAttemptAt", "ocurrioEn"));
        String leaseId = UUID.randomUUID().toString();
        Update claim = new Update()
                .set("emailNotificationStatus", SENDING)
                .set("emailNotificationLeaseId", leaseId)
                .set("emailNotificationLeaseUntil", now.plusSeconds(leaseSeconds));
        return mongo.findAndModify(query, claim,
                FindAndModifyOptions.options().returnNew(true), SecurityActivityEvent.class);
    }

    private void deliver(SecurityActivityEvent event) {
        try {
            Usuario user = users.findById(event.getUsuarioId())
                    .orElseThrow(() -> new IllegalStateException("No se encontró la cuenta del aviso."));
            emailService.enviarNotificacionLogin(user.getCorreo(), user.getNombre());
            updateOwned(event, new Update()
                    .set("emailNotificationStatus", SENT)
                    .set("emailNotificationSentAt", Instant.now())
                    .unset("emailNotificationNextAttemptAt")
                    .unset("emailNotificationLeaseUntil")
                    .unset("emailNotificationLeaseId")
                    .unset("emailNotificationLastError"));
        } catch (RuntimeException exception) {
            scheduleRetry(event, exception);
        }
    }

    private void scheduleRetry(SecurityActivityEvent event, RuntimeException exception) {
        int attempts = event.getEmailNotificationAttempts() + 1;
        boolean exhausted = attempts >= maxAttempts;
        long backoff = Math.min(MAX_BACKOFF_SECONDS, 5L << Math.min(attempts - 1, 10));
        Update retry = new Update()
                .set("emailNotificationStatus", exhausted ? FAILED : PENDING)
                .set("emailNotificationAttempts", attempts)
                .set("emailNotificationLastError", exception.getClass().getSimpleName())
                .unset("emailNotificationLeaseUntil")
                .unset("emailNotificationLeaseId");
        if (exhausted) {
            retry.unset("emailNotificationNextAttemptAt");
        } else {
            retry.set("emailNotificationNextAttemptAt", Instant.now().plusSeconds(backoff));
        }
        updateOwned(event, retry);
        LOGGER.warn("Falló un aviso de inicio de sesión; intento {} de {}, estado={}",
                attempts, maxAttempts, exhausted ? FAILED : PENDING);
    }

    private void releaseClaim(SecurityActivityEvent event) {
        Update release = new Update()
                .set("emailNotificationStatus", PENDING)
                .set("emailNotificationNextAttemptAt", Instant.now().plusSeconds(1))
                .unset("emailNotificationLeaseUntil")
                .unset("emailNotificationLeaseId");
        updateOwned(event, release);
    }

    private void updateOwned(SecurityActivityEvent event, Update update) {
        Query ownership = Query.query(Criteria.where("_id").is(event.getId())
                .and("emailNotificationStatus").is(SENDING)
                .and("emailNotificationLeaseId").is(event.getEmailNotificationLeaseId()));
        mongo.updateFirst(ownership, update, SecurityActivityEvent.class);
    }
}
