package com.Servicio.Pagos.repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.data.mongodb.repository.MongoRepository;

import com.Servicio.Pagos.dominio.EstadoPago;
import com.Servicio.Pagos.model.PagoPersistido;

public interface PagoRepository extends MongoRepository<PagoPersistido, String> {

    Optional<PagoPersistido> findByReferencia(String referencia);

    List<PagoPersistido> findByEstado(EstadoPago estado);

    List<PagoPersistido> findByEstadoAndCreadoEnLessThanEqual(EstadoPago estado, Instant cutoff);
}
