package com.Servicio.RecargasMovil.service;

import java.util.List;

import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.BulkOperations;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import com.Servicio.RecargasMovil.model.ContadorRecargas;
import com.Servicio.RecargasMovil.model.RecargaMovil;

@Service
public class NumeroTransaccionService {

    private static final int BULK_BATCH_SIZE = 500;
    private final MongoTemplate mongoTemplate;
    private volatile boolean initialized;

    public NumeroTransaccionService(MongoTemplate mongoTemplate) {
        this.mongoTemplate = mongoTemplate;
    }

    public long siguienteNumero() {
        initializeIfNeeded();
        ContadorRecargas counter = mongoTemplate.findAndModify(
                Query.query(Criteria.where("_id").is(ContadorRecargas.ID_TRANSACCIONES)),
                new Update().inc("valor", 1),
                FindAndModifyOptions.options().returnNew(true),
                ContadorRecargas.class);
        if (counter == null) {
            throw new IllegalStateException("No se pudo reservar el número de transacción.");
        }
        return counter.getValor();
    }

    public void initializeIfNeeded() {
        if (initialized) return;
        synchronized (this) {
            if (initialized) return;

            List<RecargaMovil> transactions = mongoTemplate.find(
                    new Query().with(Sort.by(Sort.Direction.ASC, "fecha")
                            .and(Sort.by(Sort.Direction.ASC, "_id"))),
                    RecargaMovil.class);
            ContadorRecargas counter = mongoTemplate.findById(
                    ContadorRecargas.ID_TRANSACCIONES, ContadorRecargas.class);
            long highest = counter == null ? 0 : counter.getValor();
            for (RecargaMovil transaction : transactions) {
                if (transaction.getNumeroTransaccion() != null) {
                    highest = Math.max(highest, transaction.getNumeroTransaccion());
                }
            }

            BulkOperations bulk = null;
            int pendingUpdates = 0;
            for (RecargaMovil transaction : transactions) {
                if (transaction.getNumeroTransaccion() != null) continue;
                long next = ++highest;
                if (bulk == null) {
                    bulk = mongoTemplate.bulkOps(BulkOperations.BulkMode.UNORDERED, RecargaMovil.class);
                }
                bulk.updateOne(
                        Query.query(Criteria.where("_id").is(transaction.getOperacionId())
                                .and("numeroTransaccion").exists(false)),
                        new Update().set("numeroTransaccion", next));
                pendingUpdates++;
                if (pendingUpdates == BULK_BATCH_SIZE) {
                    bulk.execute();
                    bulk = null;
                    pendingUpdates = 0;
                }
            }
            if (bulk != null && pendingUpdates > 0) bulk.execute();

            if (counter == null) {
                try {
                    mongoTemplate.insert(new ContadorRecargas(
                            ContadorRecargas.ID_TRANSACCIONES, highest));
                } catch (DuplicateKeyException concurrentInitialization) {
                    ContadorRecargas existing = mongoTemplate.findById(
                            ContadorRecargas.ID_TRANSACCIONES, ContadorRecargas.class);
                    if (existing != null && highest > existing.getValor()) {
                        mongoTemplate.updateFirst(
                                Query.query(Criteria.where("_id").is(ContadorRecargas.ID_TRANSACCIONES)),
                                new Update().set("valor", highest),
                                ContadorRecargas.class);
                    }
                }
            } else if (highest > counter.getValor()) {
                mongoTemplate.updateFirst(
                        Query.query(Criteria.where("_id").is(ContadorRecargas.ID_TRANSACCIONES)),
                        new Update().set("valor", highest),
                        ContadorRecargas.class);
            }
            initialized = true;
        }
    }
}
