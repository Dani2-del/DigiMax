package com.Servicio.Acceso.repository;

import java.util.List;

import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import com.Servicio.Acceso.model.SecurityActivityEvent;

public interface SecurityActivityEventRepository extends MongoRepository<SecurityActivityEvent, String> {
    List<SecurityActivityEvent> findTop30ByUsuarioIdOrderByOcurrioEnDesc(String usuarioId);
    Page<SecurityActivityEvent> findByUsuarioIdOrderByOcurrioEnDesc(String usuarioId, Pageable pageable);
}
