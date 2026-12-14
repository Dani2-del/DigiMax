package com.Servicio.Pagos.proveedor;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.Servicio.Pagos.dominio.EstadoPago;
import com.Servicio.Pagos.model.PagoPersistido;

public interface AlmacenPagos {

    Optional<PagoPersistido> buscarPorId(String id);

    Optional<PagoPersistido> buscarPorReferencia(String referencia);

    PagoPersistido insertar(PagoPersistido pago);

    Optional<PagoPersistido> cambiarEstadoPendiente(
            String id, EstadoPago nuevoEstado, Instant fecha, String origen);

    List<PagoPersistido> buscarPendientes();

    List<PagoPersistido> buscarPendientesHasta(Instant limite);
}
