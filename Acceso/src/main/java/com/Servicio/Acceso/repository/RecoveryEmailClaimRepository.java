package com.Servicio.Acceso.repository;

import java.util.Optional;

import org.springframework.data.mongodb.repository.MongoRepository;

import com.Servicio.Acceso.model.RecoveryEmailClaim;

public interface RecoveryEmailClaimRepository extends MongoRepository<RecoveryEmailClaim, String> {
    Optional<RecoveryEmailClaim> findByUsuarioId(String usuarioId);
}
