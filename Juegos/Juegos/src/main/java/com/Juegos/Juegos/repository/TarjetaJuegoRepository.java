package com.Juegos.Juegos.repository;

import java.util.List;
import org.springframework.data.mongodb.repository.MongoRepository;
import com.Juegos.Juegos.model.TarjetaJuego;

public interface TarjetaJuegoRepository extends MongoRepository<TarjetaJuego, String> {
    List<TarjetaJuego> findByActivoTrueOrderByPlataformaAscPrecioCopAsc();
}
