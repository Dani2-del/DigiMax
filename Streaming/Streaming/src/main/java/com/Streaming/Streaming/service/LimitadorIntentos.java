package com.Streaming.Streaming.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Limita los intentos fallidos de activación por usuario para frenar la adivinación de códigos.
 * Permite {@code maximo} fallos dentro de la ventana; al superarlos bloquea hasta que el fallo
 * más antiguo salga de ella. Vive en memoria: protege cada instancia del servicio.
 */
public class LimitadorIntentos {

    private final Clock clock;
    private final int maximo;
    private final Duration ventana;
    private final ConcurrentHashMap<String, Deque<Instant>> fallos = new ConcurrentHashMap<>();

    public LimitadorIntentos(Clock clock, int maximo, Duration ventana) {
        this.clock = clock;
        this.maximo = maximo;
        this.ventana = ventana;
    }

    public boolean bloqueado(String clave) {
        Deque<Instant> registro = fallos.get(clave);
        if (registro == null) {
            return false;
        }
        synchronized (registro) {
            purgar(registro);
            return registro.size() >= maximo;
        }
    }

    public void registrarFallo(String clave) {
        Deque<Instant> registro = fallos.computeIfAbsent(clave, ignored -> new ArrayDeque<>());
        synchronized (registro) {
            purgar(registro);
            registro.addLast(clock.instant());
        }
    }

    public void reiniciar(String clave) {
        fallos.remove(clave);
    }

    private void purgar(Deque<Instant> registro) {
        Instant limite = clock.instant().minus(ventana);
        while (!registro.isEmpty() && !registro.peekFirst().isAfter(limite)) {
            registro.removeFirst();
        }
    }
}
