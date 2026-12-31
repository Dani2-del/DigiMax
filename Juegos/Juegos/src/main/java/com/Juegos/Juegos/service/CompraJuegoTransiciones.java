package com.Juegos.Juegos.service;

import java.time.LocalDateTime;
import java.util.Optional;

import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Component;

import com.Juegos.Juegos.model.CompraJuego;

@Component
public class CompraJuegoTransiciones {
    private final MongoTemplate mongo;
    public CompraJuegoTransiciones(MongoTemplate mongo) { this.mongo = mongo; }

    public Optional<CompraJuego> aplicarPago(String id, String proveedor, String estadoPago, LocalDateTime ahora) {
        String estado = switch (estadoPago) {
            case "PENDIENTE" -> CompraJuego.PENDING;
            case "APROBADO" -> CompraJuego.PAID;
            case "RECHAZADO", "CANCELADO" -> CompraJuego.REJECTED;
            default -> throw new IllegalStateException("Pagos devolvió un estado no reconocido: " + estadoPago);
        };
        Query query = new Query(Criteria.where("operacionId").is(id)
                .and("estado").in(CompraJuego.PROCESSING, CompraJuego.PENDING));
        Update update = new Update().set("estado", estado).set("estadoPago", estadoPago)
                .set("idPagoProveedor", proveedor).set("actualizadaEn", ahora);
        return Optional.ofNullable(mongo.findAndModify(query, update,
                FindAndModifyOptions.options().returnNew(true), CompraJuego.class));
    }

    public Optional<CompraJuego> asignarCodigoDemo(String id, String codigo, LocalDateTime ahora) {
        Query query = new Query(Criteria.where("operacionId").is(id)
                .and("estado").is(CompraJuego.PAID).and("codigoDemo").is(null));
        Update update = new Update().set("codigoDemo", codigo).set("actualizadaEn", ahora);
        return Optional.ofNullable(mongo.findAndModify(query, update,
                FindAndModifyOptions.options().returnNew(true), CompraJuego.class));
    }
}
