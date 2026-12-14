package com.Servicio.Pagos.proveedor;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicReference;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Repository;

import com.Servicio.Pagos.dominio.EstadoPago;
import com.Servicio.Pagos.model.PagoPersistido;

/** Test helper for the provider's direct unit construction; the application uses MongoDB. */
@Repository
@ConditionalOnProperty(name = "pagos.persistencia", havingValue = "memoria")
public final class AlmacenPagosEnMemoria implements AlmacenPagos {

    private final ConcurrentMap<String, PagoPersistido> porId = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, String> porReferencia = new ConcurrentHashMap<>();

    @Override
    public Optional<PagoPersistido> buscarPorId(String id) {
        return Optional.ofNullable(porId.get(id));
    }

    @Override
    public Optional<PagoPersistido> buscarPorReferencia(String referencia) {
        String id = porReferencia.get(referencia);
        return id == null ? Optional.empty() : buscarPorId(id);
    }

    @Override
    public PagoPersistido insertar(PagoPersistido pago) {
        if (porId.putIfAbsent(pago.getId(), pago) != null) {
            throw new DuplicateKeyException("Referencia o identificador de pago duplicado.");
        }
        if (porReferencia.putIfAbsent(pago.getReferencia(), pago.getId()) != null) {
            porId.remove(pago.getId(), pago);
            throw new DuplicateKeyException("Referencia o identificador de pago duplicado.");
        }
        return pago;
    }

    @Override
    public Optional<PagoPersistido> cambiarEstadoPendiente(
            String id, EstadoPago nuevoEstado, Instant fecha, String origen) {
        AtomicReference<PagoPersistido> changed = new AtomicReference<>();
        porId.computeIfPresent(id, (key, actual) -> {
            if (actual.getEstado() != EstadoPago.PENDIENTE) {
                return actual;
            }
            actual.setEstado(nuevoEstado);
            actual.setActualizadoEn(fecha);
            actual.getHistorialEstados().add(new PagoPersistido.CambioEstado(nuevoEstado, fecha, origen));
            changed.set(actual);
            return actual;
        });
        return Optional.ofNullable(changed.get());
    }

    @Override
    public List<PagoPersistido> buscarPendientes() {
        return porId.values().stream().filter(pago -> pago.getEstado() == EstadoPago.PENDIENTE).toList();
    }

    @Override
    public List<PagoPersistido> buscarPendientesHasta(Instant limite) {
        return porId.values().stream()
                .filter(pago -> pago.getEstado() == EstadoPago.PENDIENTE)
                .filter(pago -> !pago.getCreadoEn().isAfter(limite))
                .toList();
    }
}
