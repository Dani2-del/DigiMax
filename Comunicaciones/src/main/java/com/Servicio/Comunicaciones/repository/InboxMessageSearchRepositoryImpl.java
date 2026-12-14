package com.Servicio.Comunicaciones.repository;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;

import com.Servicio.Comunicaciones.model.InboxMessage;

public class InboxMessageSearchRepositoryImpl implements InboxMessageSearchRepository {

    private final MongoTemplate mongoTemplate;

    public InboxMessageSearchRepositoryImpl(MongoTemplate mongoTemplate) {
        this.mongoTemplate = mongoTemplate;
    }

    @Override
    public Page<InboxMessage> searchInbox(String recipientId, boolean historyView, String search,
            String status, String category, Pageable pageable) {
        List<Criteria> filters = new ArrayList<>();
        filters.add(Criteria.where("recipientId").is(recipientId));

        String safeStatus = status == null ? "ALL" : status;
        if (!historyView) {
            filters.add(Criteria.where("archivedAt").is(null));
            if ("UNREAD".equals(safeStatus)) {
                filters.add(Criteria.where("readAt").is(null));
            } else if ("READ".equals(safeStatus)) {
                filters.add(Criteria.where("readAt").exists(true).ne(null));
            }
        } else if ("ARCHIVED".equals(safeStatus)) {
            filters.add(Criteria.where("archivedAt").exists(true).ne(null));
        } else if ("UNREAD".equals(safeStatus)) {
            filters.add(Criteria.where("archivedAt").is(null));
            filters.add(Criteria.where("readAt").is(null));
        } else if ("READ".equals(safeStatus)) {
            filters.add(Criteria.where("archivedAt").is(null));
            filters.add(Criteria.where("readAt").exists(true).ne(null));
        }

        if (category != null && !category.isBlank() && !"ALL".equals(category)) {
            if ("GENERAL".equals(category)) {
                filters.add(new Criteria().orOperator(
                        Criteria.where("category").is("GENERAL"),
                        Criteria.where("category").is(null)));
            } else {
                filters.add(Criteria.where("category").is(category));
            }
        }

        if (search != null && !search.isBlank()) {
            Pattern literalSearch = Pattern.compile(Pattern.quote(search.trim()), Pattern.CASE_INSENSITIVE);
            filters.add(new Criteria().orOperator(
                    Criteria.where("subject").regex(literalSearch),
                    Criteria.where("body").regex(literalSearch),
                    Criteria.where("service").regex(literalSearch)));
        }

        Criteria criteria = new Criteria().andOperator(filters.toArray(Criteria[]::new));
        Query pageQuery = Query.query(criteria).with(pageable);
        Query countQuery = Query.query(criteria);
        List<InboxMessage> results = mongoTemplate.find(pageQuery, InboxMessage.class);
        long total = mongoTemplate.count(countQuery, InboxMessage.class);
        return new PageImpl<>(results, pageable, total);
    }
}
