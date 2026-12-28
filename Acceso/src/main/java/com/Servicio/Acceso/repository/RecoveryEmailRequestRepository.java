package com.Servicio.Acceso.repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.data.mongodb.repository.MongoRepository;

import com.Servicio.Acceso.model.RecoveryEmailRequest;

public interface RecoveryEmailRequestRepository extends MongoRepository<RecoveryEmailRequest, String> {
    Optional<RecoveryEmailRequest> findFirstByRequesterUserIdAndRequestExpiresAtAfterOrderByCreatedAtDesc(
            String requesterUserId, Instant now);

    List<RecoveryEmailRequest> findByRecipientUserIdAndConsentRequiredTrueAndConsentApprovedFalseAndConsentRejectedFalseAndRequestExpiresAtAfterOrderByCreatedAtDesc(
            String recipientUserId, Instant now);

    long countByRecoveryEmailAndCreatedAtAfter(String recoveryEmail, Instant since);

    long countByRequesterUserIdAndCreatedAtAfter(String requesterUserId, Instant since);
}
