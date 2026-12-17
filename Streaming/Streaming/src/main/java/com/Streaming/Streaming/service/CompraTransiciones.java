package com.Streaming.Streaming.service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Component;

import com.Streaming.Streaming.model.CompraStreaming;

/**
 * Transiciones de estado de una compra, todas atómicas en MongoDB.
 *
 * <p>Nunca se reescribe el documento completo: el pago se puede confirmar al mismo tiempo desde
 * la pantalla del cliente y desde la conciliación programada, y una escritura completa con datos
 * viejos podría deshacer un avance. Cada método actualiza solo lo suyo y solo si la compra sigue
 * en el estado esperado; el valor devuelto indica si <em>esta</em> llamada hizo la transición.
 */
@Component
public class CompraTransiciones {

    /** Quién pide enviar el código y, por tanto, qué límites se aplican. */
    public enum ReglaEnvio {
        /** Primer envío y reintentos tras un fallo. */
        AUTOMATICO,
        /** La persona pide reenviar su código (límite de intentos y espera entre envíos). */
        REENVIO_USUARIO,
        /** Un administrador reenvía sin límites. */
        REENVIO_ADMIN
    }

    private static final FindAndModifyOptions DEVOLVER_NUEVO = FindAndModifyOptions.options().returnNew(true);

    private final MongoTemplate mongo;

    public CompraTransiciones(MongoTemplate mongo) {
        this.mongo = mongo;
    }

    /**
     * Aplica el resultado informado por Pagos. Solo avanza compras que aún esperan el pago;
     * cuando el pago queda aprobado deja la entrega del correo pendiente.
     */
    public Optional<CompraStreaming> aplicarResultadoPago(
            String compraId, String idProveedor, String estadoPago, LocalDateTime ahora) {
        String nuevoEstado = switch (estadoPago) {
            case "PENDIENTE" -> CompraStreaming.STATUS_PAYMENT_PENDING;
            case "APROBADO" -> CompraStreaming.STATUS_PAID;
            case "RECHAZADO", "CANCELADO" -> CompraStreaming.STATUS_REJECTED;
            default -> throw new IllegalStateException(
                    "Pagos devolvió un estado de pago no reconocido: " + estadoPago);
        };
        Query query = new Query(Criteria.where("operacionId").is(compraId)
                .and("estado").in(CompraStreaming.STATUS_PROCESSING, CompraStreaming.STATUS_PAYMENT_PENDING));
        Update update = new Update()
                .set("estado", nuevoEstado)
                .set("idPagoProveedor", idProveedor)
                .set("estadoPago", estadoPago)
                .set("actualizadaEn", ahora);
        if (CompraStreaming.STATUS_PAID.equals(nuevoEstado)) {
            update.set("estadoCorreo", CompraStreaming.MAIL_PENDING);
        }
        return Optional.ofNullable(mongo.findAndModify(query, update, DEVOLVER_NUEVO, CompraStreaming.class));
    }

    /**
     * Reclama el envío del código guardando el hash del código nuevo. Devuelve la compra solo a
     * quien ganó el reclamo, así que un solo proceso envía el correo aunque haya varios intentos
     * simultáneos. Mientras dura el bloqueo nadie más (salvo un administrador) puede reclamar.
     */
    public Optional<CompraStreaming> reclamarEnvio(
            String compraId,
            String codigoHash,
            ReglaEnvio regla,
            int intentosMaximos,
            LocalDateTime ahora,
            LocalDateTime bloqueoHasta) {
        List<Criteria> condiciones = new ArrayList<>();
        condiciones.add(Criteria.where("operacionId").is(compraId));
        condiciones.add(Criteria.where("estado").is(CompraStreaming.STATUS_PAID));
        switch (regla) {
            case AUTOMATICO -> condiciones.add(Criteria.where("estadoCorreo")
                    .in(CompraStreaming.MAIL_PENDING, CompraStreaming.MAIL_FAILED));
            case REENVIO_USUARIO -> condiciones.add(Criteria.where("estadoCorreo")
                    .in(CompraStreaming.MAIL_PENDING, CompraStreaming.MAIL_FAILED, CompraStreaming.MAIL_SENT));
            case REENVIO_ADMIN -> { }
        }
        if (regla != ReglaEnvio.REENVIO_ADMIN) {
            condiciones.add(Criteria.where("intentosCorreo").lt(intentosMaximos));
            condiciones.add(new Criteria().orOperator(
                    Criteria.where("correoBloqueadoHasta").is(null),
                    Criteria.where("correoBloqueadoHasta").lt(ahora)));
        }
        Query query = new Query(new Criteria().andOperator(condiciones.toArray(Criteria[]::new)));
        Update update = new Update()
                .set("codigoHash", codigoHash)
                .set("codigoEmitidoEn", ahora)
                .set("correoBloqueadoHasta", bloqueoHasta)
                .set("actualizadaEn", ahora)
                .inc("intentosCorreo", 1);
        return Optional.ofNullable(mongo.findAndModify(query, update, DEVOLVER_NUEVO, CompraStreaming.class));
    }

    /** Registra el resultado del envío. {@code bloqueoHasta} fija la espera hasta el próximo envío. */
    public void registrarCorreo(
            String compraId, String estadoCorreo, LocalDateTime ahora, LocalDateTime bloqueoHasta) {
        Update update = new Update().set("estadoCorreo", estadoCorreo).set("actualizadaEn", ahora);
        if (bloqueoHasta == null) {
            update.unset("correoBloqueadoHasta");
        } else {
            update.set("correoBloqueadoHasta", bloqueoHasta);
        }
        mongo.updateFirst(new Query(Criteria.where("operacionId").is(compraId)), update, CompraStreaming.class);
    }

    /**
     * Activa la suscripción si el código sigue vigente para esa compra. Elimina el hash para que
     * el código no pueda usarse otra vez.
     */
    public Optional<CompraStreaming> activar(
            String compraId, String codigoHash, LocalDateTime ahora, LocalDateTime venceEn) {
        Query query = new Query(Criteria.where("operacionId").is(compraId)
                .and("codigoHash").is(codigoHash)
                .and("estado").is(CompraStreaming.STATUS_PAID));
        Update update = new Update()
                .set("estado", CompraStreaming.STATUS_ACTIVATED)
                .set("activadaEn", ahora)
                .set("venceEn", venceEn)
                .set("actualizadaEn", ahora)
                .unset("codigoHash");
        return Optional.ofNullable(mongo.findAndModify(query, update, DEVOLVER_NUEVO, CompraStreaming.class));
    }
}
