package com.Servicio.Acceso.service;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClientException;

import com.Servicio.Acceso.model.Usuario;
import com.Servicio.Acceso.repository.UsuarioRepository;
import com.Servicio.Acceso.service.CommunicationsClient.SendMessageRequest;

@Service
public class AdminMessageBroadcastWorker {

    private static final int BATCH_SIZE = 100;
    private static final Logger logger = LoggerFactory.getLogger(AdminMessageBroadcastWorker.class);

    private final UsuarioRepository usuarios;
    private final CommunicationsClient communications;
    private final EmailService emailService;
    private final AdminMessageBroadcastJobStore jobs;

    public AdminMessageBroadcastWorker(UsuarioRepository usuarios, CommunicationsClient communications,
            EmailService emailService, AdminMessageBroadcastJobStore jobs) {
        this.usuarios = usuarios;
        this.communications = communications;
        this.emailService = emailService;
        this.jobs = jobs;
    }

    @Async("adminMessageBroadcastExecutor")
    public void sendToAll(String jobId, String owner, String accessToken, String subject, String body,
            String category) {
        try (Stream<Usuario> recipients = usuarios.streamActiveRecipients()) {
            process(jobId, accessToken, subject, body, category,
                    recipients.map(user -> new BroadcastRecipient(user.getId(),
                            user.getNombre() == null || user.getNombre().isBlank() ? user.getCorreo() : user.getNombre(),
                            user.getCorreo())).iterator());
        } catch (Exception exception) {
            markInterrupted(jobId, owner, exception);
        }
    }

    @Async("adminMessageBroadcastExecutor")
    public void sendToGroup(String jobId, String accessToken, String subject, String body,
            String category, List<BroadcastRecipient> recipients) {
        process(jobId, accessToken, subject, body, category, recipients.iterator());
    }

    private void process(String jobId, String accessToken, String subject, String body,
            String category, Iterator<BroadcastRecipient> recipients) {
        long processed = 0;
        long sent = 0;
        long failed = 0;
        long emailFailed = 0;
        List<SendMessageRequest> batch = new ArrayList<>(BATCH_SIZE);
        List<BroadcastRecipient> batchRecipients = new ArrayList<>(BATCH_SIZE);
        try {
            while (recipients.hasNext()) {
                BroadcastRecipient recipient = recipients.next();
                batchRecipients.add(recipient);
                batch.add(new SendMessageRequest(recipient.id(), recipient.name(), subject, body,
                        null, null, category));
                if (batch.size() == BATCH_SIZE) {
                    long[] counts = deliver(accessToken, batch);
                    sent += counts[0];
                    failed += counts[1];
                    if (counts[0] == batch.size()) {
                        emailFailed += sendEmailNotices(batchRecipients, subject, body);
                    }
                    processed += batch.size();
                    jobs.update(jobId, processed, sent, failed, emailFailed, "RUNNING",
                            "Procesando cuentas activas.");
                    batch.clear();
                    batchRecipients.clear();
                }
            }
            if (!batch.isEmpty()) {
                long[] counts = deliver(accessToken, batch);
                sent += counts[0];
                failed += counts[1];
                if (counts[0] == batch.size()) {
                    emailFailed += sendEmailNotices(batchRecipients, subject, body);
                }
                processed += batch.size();
                jobs.update(jobId, processed, sent, failed, emailFailed, "RUNNING", "Finalizando el envio.");
            }
            jobs.update(jobId, processed, sent, failed, emailFailed,
                    failed == 0 ? "COMPLETED" : "COMPLETED_WITH_ERRORS",
                    failed == 0 ? "Envio completado." : "Envio completado con algunos errores.");
        } catch (Exception exception) {
            logger.error("Se interrumpio el envio masivo {} despues de procesar {} destinatarios.",
                    jobId, processed, exception);
            jobs.update(jobId, processed, sent, failed, emailFailed, "FAILED",
                    "El proceso se interrumpio antes de completar todos los envios.");
        }
    }

    private void markInterrupted(String jobId, String owner, Exception exception) {
        logger.error("No se pudo leer la lista de cuentas para el envio masivo {}.", jobId, exception);
        AdminMessageBroadcastJobStore.Job current = jobs.findOwned(jobId, owner);
        long processed = current == null ? 0 : current.processed();
        long sent = current == null ? 0 : current.sent();
        long failed = current == null ? 0 : current.failed();
        long emailFailed = current == null ? 0 : current.emailFailed();
        jobs.update(jobId, processed, sent, failed, emailFailed, "FAILED",
                "No se pudo completar la lectura de cuentas activas.");
    }

    private int sendEmailNotices(List<BroadcastRecipient> recipients, String subject, String body) {
        List<String> emails = recipients.stream().map(BroadcastRecipient::email).toList();
        return emailService.enviarNotificacionMensajeAdministracion(emails, subject, body);
    }

    private long[] deliver(String accessToken, List<SendMessageRequest> batch) {
        try {
            communications.sendBatch(accessToken, List.copyOf(batch));
            return new long[] { batch.size(), 0 };
        } catch (RestClientException exception) {
            logger.warn("Fallo un lote de {} mensajes del envio masivo.", batch.size(), exception);
            return new long[] { 0, batch.size() };
        }
    }

    public record BroadcastRecipient(String id, String name, String email) { }
}
