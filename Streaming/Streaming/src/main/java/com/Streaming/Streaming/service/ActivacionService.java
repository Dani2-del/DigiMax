package com.Streaming.Streaming.service;

import java.time.Clock;
import java.time.LocalDateTime;

import org.springframework.stereotype.Service;

import com.Streaming.Streaming.model.CompraStreaming;
import com.Streaming.Streaming.repository.CompraStreamingRepository;

/**
 * Activa un servicio de streaming a partir del código recibido por correo.
 *
 * <p>El código solo sirve para la cuenta que hizo la compra, una sola vez, y los intentos
 * fallidos se limitan por usuario. Todos los fallos devuelven el mismo mensaje para no revelar
 * si un código existe, ya se usó o pertenece a otra persona.
 */
@Service
public class ActivacionService {

    public static final String MENSAJE_CODIGO_INVALIDO =
            "El código no es válido o ya fue usado. Revisa el correo más reciente que te enviamos.";

    private final CompraStreamingRepository compras;
    private final CompraTransiciones transiciones;
    private final LimitadorIntentos limitador;
    private final Clock clock;

    public ActivacionService(
            CompraStreamingRepository compras,
            CompraTransiciones transiciones,
            LimitadorIntentos limitador,
            Clock clock) {
        this.compras = compras;
        this.transiciones = transiciones;
        this.limitador = limitador;
        this.clock = clock;
    }

    public CompraStreaming activar(String usuarioId, String codigoIngresado) {
        if (limitador.bloqueado(usuarioId)) {
            throw new ActivacionBloqueadaException();
        }
        String normalizado = CodigoActivacion.normalizar(codigoIngresado);
        if (!CodigoActivacion.formatoValido(normalizado)) {
            throw fallo(usuarioId);
        }
        String hash = CodigoActivacion.hash(normalizado);
        CompraStreaming compra = compras.findByCodigoHashAndUsuarioId(hash, usuarioId)
                .filter(item -> CompraStreaming.STATUS_PAID.equals(item.getEstado()))
                .orElseThrow(() -> fallo(usuarioId));

        LocalDateTime ahora = LocalDateTime.now(clock);
        CompraStreaming activada = transiciones
                .activar(compra.getOperacionId(), hash, ahora, ahora.plusDays(compra.getDuracionDias()))
                .orElseThrow(() -> fallo(usuarioId));
        limitador.reiniciar(usuarioId);
        return activada;
    }

    private IllegalArgumentException fallo(String usuarioId) {
        limitador.registrarFallo(usuarioId);
        return new IllegalArgumentException(MENSAJE_CODIGO_INVALIDO);
    }

    /** Demasiados códigos incorrectos seguidos. */
    public static class ActivacionBloqueadaException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        public ActivacionBloqueadaException() {
            super("Ingresaste demasiados códigos incorrectos. Espera unos minutos antes de intentarlo de nuevo.");
        }
    }
}
