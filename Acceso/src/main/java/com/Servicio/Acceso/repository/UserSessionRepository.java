package com.Servicio.Acceso.repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.data.mongodb.repository.MongoRepository;

import com.Servicio.Acceso.model.UserSession;

public interface UserSessionRepository extends MongoRepository<UserSession, String> {

    List<UserSession> findByUsuarioIdAndRevocadaEnIsNullAndExpiraEnAfterOrderByCreadaEnDesc(
            String usuarioId, Instant now);

    Optional<UserSession> findByIdAndUsuarioIdAndRevocadaEnIsNullAndExpiraEnAfter(
            String id, String usuarioId, Instant now);
}
