package com.Servicio.Comunicaciones.repository;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import com.Servicio.Comunicaciones.model.InboxMessage;

public interface InboxMessageSearchRepository {
    Page<InboxMessage> searchInbox(String recipientId, boolean historyView, String search,
            String status, String category, Pageable pageable);
}
