package com.Servicio.Pagos.repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Repository;

import com.Servicio.Pagos.dominio.EstadoPago;
import com.Servicio.Pagos.model.PagoPersistido;
import com.Servicio.Pagos.proveedor.AlmacenPagos;

@Repository
@ConditionalOnProperty(name = "pagos.persistencia", havingValue = "mongodb", matchIfMissing = true)
public class MongoAlmacenPagos implements AlmacenPagos {

    private final PagoRepository pagos;
    private final MongoTemplate mongoTemplate;

    public MongoAlmacenPagos(PagoRepository pagos, MongoTemplate mongoTemplate) {
        this.pagos = pagos;
        this.mongoTemplate = mongoTemplate;
    }

    @Override
    public Optional<PagoPersistido> buscarPorId(String id) {
        return pagos.findById(id);
    }

    @Override
    public Optional<PagoPersistido> buscarPorReferencia(String referencia) {
        return pagos.findByReferencia(referencia);
    }

    @Override
    public PagoPersistido insertar(PagoPersistido pago) {
        return pagos.insert(pago);
    }

    @Override
    public Optional<PagoPersistido> cambiarEstadoPendiente(
            String id, EstadoPago nuevoEstado, Instant fecha, String origen) {
        Query query = Query.query(Criteria.where("_id").is(id)
                .and("estado").is(EstadoPago.PENDIENTE));
        Update update = new Update()
                .set("estado", nuevoEstado)
                .set("actualizadoEn", fecha)
                .push("historialEstados", new PagoPersistido.CambioEstado(nuevoEstado, fecha, origen));
        PagoPersistido updated = mongoTemplate.findAndModify(query, update,
                FindAndModifyOptions.options().returnNew(true), PagoPersistido.class);
        return Optional.ofNullable(updated);
    }

    @Override
    public List<PagoPersistido> buscarPendientes() {
        return pagos.findByEstado(EstadoPago.PENDIENTE);
    }

    @Override
    public List<PagoPersistido> buscarPendientesHasta(Instant limite) {
        return pagos.findByEstadoAndCreadoEnLessThanEqual(EstadoPago.PENDIENTE, limite);
    }
}
