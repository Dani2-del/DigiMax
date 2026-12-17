package com.Streaming.Streaming.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.mongodb.repository.MongoRepository;

import com.Streaming.Streaming.model.CompraStreaming;

public interface CompraStreamingRepository extends MongoRepository<CompraStreaming, String> {

    List<CompraStreaming> findByUsuarioIdOrderByFechaDesc(String usuarioId);

    Optional<CompraStreaming> findByCodigoHashAndUsuarioId(String codigoHash, String usuarioId);

    List<CompraStreaming> findTop100ByOrderByFechaDesc();

    /** Compras cuyo pago todavía no tiene un resultado final. */
    List<CompraStreaming> findTop50ByEstadoInOrderByFechaAsc(Collection<String> estados);

    /** Compras pagadas cuyo código aún no se entregó por correo. */
    List<CompraStreaming> findTop50ByEstadoAndEstadoCorreoInAndIntentosCorreoLessThanOrderByFechaAsc(
            String estado, Collection<String> estadosCorreo, int intentosMaximos);
}
