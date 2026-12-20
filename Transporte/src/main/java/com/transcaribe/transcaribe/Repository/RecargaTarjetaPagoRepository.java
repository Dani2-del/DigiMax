package com.transcaribe.transcaribe.Repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.mongodb.repository.MongoRepository;

import com.transcaribe.transcaribe.Model.RecargaTarjetaPago;

public interface RecargaTarjetaPagoRepository extends MongoRepository<RecargaTarjetaPago, String> {
    Optional<RecargaTarjetaPago> findByUsuarioIdAndOperationId(String usuarioId, String operationId);
    List<RecargaTarjetaPago> findTop200ByEstadoInOrderByActualizadoEnAsc(List<String> estados);
}
