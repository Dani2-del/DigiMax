package com.Servicio.Acceso.repository;

import org.springframework.data.mongodb.repository.MongoRepository;

import com.Servicio.Acceso.model.AccountRecoveryChallenge;

public interface AccountRecoveryChallengeRepository
        extends MongoRepository<AccountRecoveryChallenge, String> {
}
