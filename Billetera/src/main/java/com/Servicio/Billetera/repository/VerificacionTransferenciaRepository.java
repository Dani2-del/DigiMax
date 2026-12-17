package com.Servicio.Billetera.repository;

import org.springframework.data.mongodb.repository.MongoRepository;

import com.Servicio.Billetera.model.VerificacionTransferencia;

public interface VerificacionTransferenciaRepository
        extends MongoRepository<VerificacionTransferencia, String> {
}
