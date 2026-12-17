package com.Streaming.Streaming.service;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import com.Streaming.Streaming.model.CompraStreaming;
import com.Streaming.Streaming.repository.CompraStreamingRepository;
import com.Streaming.Streaming.service.CompraTransiciones.ReglaEnvio;

/**
 * Emite el código de activación de una compra pagada y lo envía por correo.
 *
 * <p>El código en claro solo existe en memoria durante el envío: en la base de datos queda su
 * hash. Por eso, si el correo falla, el reintento genera un código nuevo (y el anterior deja de
 * servir) en lugar de intentar recuperar uno que nunca se guardó.
 */
@Service
public class EntregaCodigoService {

    /** Resultado de un intento de entrega. */
    public enum Resultado { ENVIADO, FALLIDO, OMITIDO }

    private static final Logger LOGGER = LoggerFactory.getLogger(EntregaCodigoService.class);

    private final CompraStreamingRepository compras;
    private final CompraTransiciones transiciones;
    private final CorreoClient correo;
    private final SecureRandom random;
    private final Clock clock;
    private final String urlPublica;
    private final int intentosMaximos;
    private final long esperaTrasFalloSegundos;
    private final long esperaEntreEnviosSegundos;

    public EntregaCodigoService(
            CompraStreamingRepository compras,
            CompraTransiciones transiciones,
            CorreoClient correo,
            SecureRandom random,
            Clock clock,
            @Value("${app.public-url:http://localhost:8091}") String urlPublica,
            @Value("${app.streaming.max-email-attempts:5}") int intentosMaximos,
            @Value("${app.streaming.email-retry-seconds:60}") long esperaTrasFalloSegundos,
            @Value("${app.streaming.email-resend-seconds:120}") long esperaEntreEnviosSegundos) {
        this.compras = compras;
        this.transiciones = transiciones;
        this.correo = correo;
        this.random = random;
        this.clock = clock;
        this.urlPublica = urlPublica.replaceAll("/+$", "");
        this.intentosMaximos = intentosMaximos;
        this.esperaTrasFalloSegundos = esperaTrasFalloSegundos;
        this.esperaEntreEnviosSegundos = esperaEntreEnviosSegundos;
    }

    /** Primer envío o reintento automático de una compra pagada. */
    public Resultado emitirYEnviar(String compraId) {
        return entregar(compraId, ReglaEnvio.AUTOMATICO);
    }

    /** La persona pide que le reenvíen su código (con límite de intentos y espera). */
    public Resultado reenviarPorUsuario(String usuarioId, String compraId) {
        CompraStreaming compra = compras.findById(compraId)
                .filter(item -> usuarioId.equals(item.getUsuarioId()))
                .orElseThrow(() -> new IllegalArgumentException("No se encontró esa compra."));
        return entregar(compra.getOperacionId(), ReglaEnvio.REENVIO_USUARIO);
    }

    /** Un administrador reenvía un código sin límites. */
    public Resultado reenviarPorAdministrador(String compraId) {
        return entregar(compraId, ReglaEnvio.REENVIO_ADMIN);
    }

    private Resultado entregar(String compraId, ReglaEnvio regla) {
        Optional<CompraStreaming> existente = compras.findById(compraId);
        if (existente.isEmpty() || !CompraStreaming.STATUS_PAID.equals(existente.get().getEstado())) {
            return Resultado.OMITIDO;
        }

        String codigo = CodigoActivacion.generar(existente.get().getPlataforma(), random);
        String hash = CodigoActivacion.hash(CodigoActivacion.normalizar(codigo));
        LocalDateTime ahora = LocalDateTime.now(clock);

        Optional<CompraStreaming> reclamada;
        try {
            reclamada = transiciones.reclamarEnvio(
                    compraId, hash, regla, intentosMaximos, ahora, ahora.plusSeconds(esperaTrasFalloSegundos));
        } catch (DuplicateKeyException colision) {
            return Resultado.OMITIDO;
        }
        if (reclamada.isEmpty()) {
            return Resultado.OMITIDO;
        }

        CompraStreaming compra = reclamada.get();
        CorreoActivacionPlantilla.Contenido contenido = CorreoActivacionPlantilla.crear(
                compra.getNombreCliente(),
                compra.getPlataforma().getNombre(),
                compra.getPlanNombre(),
                compra.getMonto(),
                compra.getDuracionDias(),
                compra.getOperacionId(),
                codigo,
                urlPublica + "/#activar");
        try {
            correo.enviar(compra.getCorreo(), contenido.asunto(), contenido.texto(), contenido.html());
        } catch (RuntimeException exception) {
            // No se registra el código ni el correo del cliente; solo la referencia de la compra.
            LOGGER.warn("Fallo el envío del código de la compra {} (intento {}): {}",
                    compraId, compra.getIntentosCorreo(), exception.getMessage());
            LocalDateTime despues = LocalDateTime.now(clock);
            transiciones.registrarCorreo(compraId, CompraStreaming.MAIL_FAILED, despues,
                    despues.plusSeconds(esperaTrasFalloSegundos));
            return Resultado.FALLIDO;
        }
        LocalDateTime despues = LocalDateTime.now(clock);
        transiciones.registrarCorreo(compraId, CompraStreaming.MAIL_SENT, despues,
                despues.plusSeconds(esperaEntreEnviosSegundos));
        LOGGER.info("Código de activación enviado para la compra {} ({}).",
                compraId, compra.getPlataforma().name());
        return Resultado.ENVIADO;
    }
}
