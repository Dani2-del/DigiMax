package com.Servicio.Acceso.repository;

import java.util.List;

import org.springframework.data.mongodb.repository.MongoRepository;

import com.Servicio.Acceso.model.SecurityTransactionReport;

public interface SecurityTransactionReportRepository extends MongoRepository<SecurityTransactionReport, String> {
    List<SecurityTransactionReport> findTop50ByUsuarioIdOrderByCreatedAtDesc(String usuarioId);
    List<SecurityTransactionReport> findTop200ByOrderByCreatedAtDesc();
    List<SecurityTransactionReport> findTop200ByServicioOrderByCreatedAtDesc(String servicio);
    boolean existsByUsuarioIdAndServicioAndOperacionIdAndEstadoIn(
            String usuarioId, String servicio, String operacionId, List<String> estados);
}
