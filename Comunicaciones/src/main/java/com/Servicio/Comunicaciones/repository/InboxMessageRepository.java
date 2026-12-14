package com.Servicio.Comunicaciones.repository;

import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.mongodb.repository.MongoRepository;

import com.Servicio.Comunicaciones.model.InboxMessage;

public interface InboxMessageRepository extends MongoRepository<InboxMessage, String>, InboxMessageSearchRepository {
    Page<InboxMessage> findByRecipientIdOrderByCreatedAtDesc(String recipientId, Pageable pageable);
    Page<InboxMessage> findByRecipientIdAndArchivedAtIsNullOrderByCreatedAtDesc(String recipientId, Pageable pageable);
    long countByRecipientId(String recipientId);
    long countByRecipientIdAndArchivedAtIsNull(String recipientId);
    long countByRecipientIdAndArchivedAtIsNullAndReadAtIsNull(String recipientId);
    Optional<InboxMessage> findTopByRecipientIdOrderByCreatedAtDesc(String recipientId);
    Optional<InboxMessage> findTopByRecipientIdAndArchivedAtIsNullOrderByCreatedAtDesc(String recipientId);
    Page<InboxMessage> findAllByOrderByCreatedAtDesc(Pageable pageable);
}
