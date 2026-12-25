package com.Juegos.Juegos.repository;

import java.util.Collection;
import java.util.List;
import org.springframework.data.mongodb.repository.MongoRepository;
import com.Juegos.Juegos.model.CompraJuego;

public interface CompraJuegoRepository extends MongoRepository<CompraJuego, String> {
    List<CompraJuego> findByUsuarioIdOrderByFechaDesc(String usuarioId);
    List<CompraJuego> findTop100ByOrderByFechaDesc();
    List<CompraJuego> findTop50ByEstadoInOrderByFechaAsc(Collection<String> estados);
    List<CompraJuego> findTop50ByEstadoAndCodigoDemoIsNullOrderByFechaAsc(String estado);
}
