package com.transcaribe.transcaribe.service;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import org.bson.Document;
import org.bson.types.Decimal128;
import com.mongodb.client.model.FindOneAndUpdateOptions;
import com.mongodb.client.model.ReturnDocument;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClientResponseException;

import com.transcaribe.transcaribe.Model.PerfilTransporte;
import com.transcaribe.transcaribe.Model.RecargaTarjetaPago;
import com.transcaribe.transcaribe.Model.SistemaTransporte;
import com.transcaribe.transcaribe.Model.Transaccion;
import com.transcaribe.transcaribe.Model.Usuario;
import com.transcaribe.transcaribe.Repository.PerfilTransporteRepository;
import com.transcaribe.transcaribe.Repository.RecargaTarjetaPagoRepository;
import com.transcaribe.transcaribe.Repository.TransaccionRepository;

@Service
public class RecargaTarjetaService {

    private static final Logger LOGGER = LoggerFactory.getLogger(RecargaTarjetaService.class);
    private static final BigDecimal MONTO_MAXIMO = new BigDecimal("1000000");

    private final RecargaTarjetaPagoRepository recargas;
    private final PerfilTransporteRepository perfiles;
    private final TransaccionRepository transacciones;
    private final MongoTemplate mongo;
    private final PagosClient pagos;
    private final EmailService emailService;

    public RecargaTarjetaService(
            RecargaTarjetaPagoRepository recargas,
            PerfilTransporteRepository perfiles,
            TransaccionRepository transacciones,
            MongoTemplate mongo,
            PagosClient pagos,
            EmailService emailService) {
        this.recargas = recargas;
        this.perfiles = perfiles;
        this.transacciones = transacciones;
        this.mongo = mongo;
        this.pagos = pagos;
        this.emailService = emailService;
    }

    public ResultadoRecarga iniciar(
            Usuario usuario, SistemaTransporte sistema, String numeroTarjeta,
            BigDecimal monto, Integer cantidadPasajes, String metodoPago, String operationId) {
        validarSolicitud(usuario, sistema, numeroTarjeta, monto, metodoPago, operationId);
        if (usuario.getTarjetas().stream().noneMatch(card -> numeroTarjeta.equals(card.getNumeroTarjeta())
                && card.getSistemaTransporte() == sistema)) {
            throw new IllegalArgumentException("La tarjeta seleccionada no pertenece a esta cuenta y sistema.");
        }
        pagos.validarConfiguracion();
        String key = UUID.fromString(operationId.trim()).toString();
        RecargaTarjetaPago pending = recargas.findByUsuarioIdAndOperationId(usuario.getId(), key).orElse(null);
        if (pending == null) {
            pending = nuevaRecarga(usuario, sistema, numeroTarjeta, monto, cantidadPasajes, metodoPago, key);
            try {
                recargas.insert(pending);
            } catch (DuplicateKeyException duplicate) {
                pending = recargas.findByUsuarioIdAndOperationId(usuario.getId(), key)
                        .orElseThrow(() -> duplicate);
            }
        } else {
            validarMismoIntento(pending, sistema, numeroTarjeta, monto, cantidadPasajes, metodoPago);
        }
        return procesar(pending);
    }

    public ResultadoRecarga consultar(Usuario usuario, String operationId) {
        if (usuario == null || usuario.getId() == null) {
            throw new IllegalArgumentException("No se encontró la cuenta autenticada.");
        }
        String key = validarOperationId(operationId);
        RecargaTarjetaPago pending = recargas.findByUsuarioIdAndOperationId(usuario.getId(), key)
                .orElseThrow(() -> new IllegalArgumentException("No se encontró esa recarga."));
        // Conciliar durante el sondeo del navegador refleja la respuesta de Pagos
        // sin depender exclusivamente del ciclo periódico en segundo plano.
        return procesar(pending);
    }

    public DetalleRecarga detalle(Usuario usuario, String operationId) {
        if (usuario == null || usuario.getId() == null) {
            throw new IllegalArgumentException("No se encontr\u00f3 la cuenta autenticada.");
        }
        String key = validarOperationId(operationId);
        RecargaTarjetaPago pending = recargas.findByUsuarioIdAndOperationId(usuario.getId(), key)
                .orElseThrow(() -> new IllegalArgumentException("No se encontr\u00f3 esa recarga."));
        String movimiento = pending.getCantidadPasajes() == null
                ? "Recarga de saldo de transporte"
                : "Recarga de " + pending.getCantidadPasajes()
                        + (pending.getCantidadPasajes() == 1 ? " pasaje" : " pasajes");
        return new DetalleRecarga(pending.getOperationId(), movimiento,
                pending.getSistemaTransporte().getNombre(), pending.getCreadoEn(), pending.getMonto(),
                pending.getEstado(), pending.getMetodoPago());
    }

    @Scheduled(fixedDelayString = "${transport.payments.reconciliation-interval-ms:15000}",
            initialDelayString = "${transport.payments.reconciliation-initial-delay-ms:15000}")
    public void conciliarPendientes() {
        for (RecargaTarjetaPago pending : recargas.findTop200ByEstadoInOrderByActualizadoEnAsc(
                List.of("PENDIENTE", "INICIANDO"))) {
            try {
                procesar(pending);
            } catch (RuntimeException exception) {
                LOGGER.warn("No se pudo conciliar recarga de Transporte operationId={}, error={}; se reintentará.",
                        pending.getOperationId(), exception.getMessage());
            }
        }
    }

    private ResultadoRecarga procesar(RecargaTarjetaPago pending) {
        long inicioNanos = System.nanoTime();
        if ("APROBADO".equals(pending.getEstado())) {
            asegurarTransaccion(pending);
            return resultado(pending);
        }
        if ("RECHAZADO".equals(pending.getEstado()) || "CANCELADO".equals(pending.getEstado())) {
            return resultado(pending);
        }

        PagosClient.Resultado payment;
        long inicioPagoNanos = System.nanoTime();
        try {
            if (pending.getIdPagoProveedor() == null || pending.getIdPagoProveedor().isBlank()) {
                payment = iniciarPago(pending);
            } else {
                try {
                    payment = pagos.consultar(pending.getIdPagoProveedor());
                } catch (RestClientResponseException exception) {
                    if (exception.getStatusCode().value() != 404) throw exception;
                    payment = iniciarPago(pending);
                }
            }
        } catch (org.springframework.web.client.RestClientException exception) {
            LOGGER.warn("Pagos no respondió para recarga de Transporte operationId={}, error={}; queda pendiente.",
                    pending.getOperationId(), exception.getMessage());
            return resultado(pending);
        }

        long pagosMs = milisegundosDesde(inicioPagoNanos);
        pending.setIdPagoProveedor(payment.idProveedor());
        pending.setUrlPago(payment.urlPago());
        pending.setActualizadoEn(LocalDateTime.now());
        String state = payment.estado().toUpperCase(Locale.ROOT);
        if ("PENDIENTE".equals(state)) {
            pending.setEstado("PENDIENTE");
            recargas.save(pending);
            return resultado(pending);
        }
        if ("RECHAZADO".equals(state) || "CANCELADO".equals(state)) {
            pending.setEstado(state);
            recargas.save(pending);
            return resultado(pending);
        }
        if (!"APROBADO".equals(state)) {
            throw new IllegalStateException("Pagos devolvió un estado no reconocido.");
        }

        long inicioAcreditacionNanos = System.nanoTime();
        acreditarUnaSolaVez(pending);
        long acreditacionMs = milisegundosDesde(inicioAcreditacionNanos);
        long inicioTransaccionNanos = System.nanoTime();
        asegurarTransaccion(pending);
        long transaccionMs = milisegundosDesde(inicioTransaccionNanos);
        notificarRecargaUnaSolaVez(pending);
        pending.setEstado("APROBADO");
        pending.setActualizadoEn(LocalDateTime.now());
        long inicioPersistenciaNanos = System.nanoTime();
        recargas.save(pending);
        long persistenciaMs = milisegundosDesde(inicioPersistenciaNanos);
        long totalMs = milisegundosDesde(inicioNanos);
        if (totalMs >= 2_000) {
            LOGGER.info("Recarga lenta de Transporte operationId={}: pagosMs={}, acreditacionMs={}, "
                            + "transaccionMs={}, persistenciaMs={}, totalMs={}",
                    pending.getOperationId(), pagosMs, acreditacionMs, transaccionMs, persistenciaMs, totalMs);
        }
        LOGGER.info("Recarga de Transporte acreditada: operationId={}, providerId={}, sistema={}, tarjeta={}.",
                pending.getOperationId(), pending.getIdPagoProveedor(), pending.getSistemaTransporte(),
                ocultar(pending.getNumeroTarjeta()));
        return resultado(pending);
    }

    private static long milisegundosDesde(long inicioNanos) {
        return java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - inicioNanos);
    }

    private void notificarRecargaUnaSolaVez(RecargaTarjetaPago pending) {
        Query query = Query.query(Criteria.where("_id").is(pending.getId())
                .and("notificacionEnviada").ne(true));
        var claimed = mongo.findAndModify(query,
                new Update().set("notificacionEnviada", true),
                FindAndModifyOptions.options().returnNew(true), RecargaTarjetaPago.class);
        if (claimed == null) return;
        try {
            PerfilTransporte perfil = perfiles.findByUsuarioId(pending.getUsuarioId()).orElse(null);
            String saldo = perfil == null ? "0" : perfil.getTarjetas().stream()
                    .filter(card -> pending.getNumeroTarjeta().equals(card.getNumeroTarjeta()))
                    .map(card -> card.getSaldo().toString()).findFirst().orElse("0");
            emailService.enviarNotificacionRecarga(pending.getCorreoPagador(),
                    pending.getNombrePagador(), pending.getMonto().doubleValue(), saldo);
        } catch (RuntimeException exception) {
            LOGGER.warn("No se pudo enviar aviso de recarga operationId={}; se conserva el intento registrado.",
                    pending.getOperationId(), exception);
        }
    }

    private PagosClient.Resultado iniciarPago(RecargaTarjetaPago pending) {
        return pagos.iniciar(referenciaPago(pending.getUsuarioId(), pending.getOperationId()),
                pending.getMonto(), "Recarga de tarjeta " + pending.getSistemaTransporte().getNombre(),
                pending.getCorreoPagador(), pending.getMetodoPago());
    }

    private void acreditarUnaSolaVez(RecargaTarjetaPago pending) {
        Document card = new Document("numeroTarjeta", pending.getNumeroTarjeta());
        if (pending.getSistemaTransporte() == SistemaTransporte.TRANSCARIBE) {
            card.append("$or", List.of(
                    new Document("sistemaTransporte", SistemaTransporte.TRANSCARIBE.name()),
                    new Document("sistemaTransporte", null)));
        } else {
            card.append("sistemaTransporte", pending.getSistemaTransporte().name());
        }
        Document query = new Document("usuarioId", pending.getUsuarioId())
                .append("recargasAplicadas", new Document("$ne", pending.getOperationId()))
                .append("tarjetas", new Document("$elemMatch", card));

        Document cardSystemMatches = pending.getSistemaTransporte() == SistemaTransporte.TRANSCARIBE
                ? new Document("$eq", List.of(
                        new Document("$ifNull", List.of("$$tarjeta.sistemaTransporte", "TRANSCARIBE")),
                        "TRANSCARIBE"))
                : new Document("$eq", List.of("$$tarjeta.sistemaTransporte",
                        pending.getSistemaTransporte().name()));
        Document cardMatches = new Document("$and", List.of(
                new Document("$eq", List.of("$$tarjeta.numeroTarjeta", pending.getNumeroTarjeta())),
                cardSystemMatches));
        Document saldoDecimal = new Document("$convert", new Document("input", "$$tarjeta.saldo")
                .append("to", "decimal").append("onNull", Decimal128.POSITIVE_ZERO));
        Document newSaldo = new Document("$add", List.of(saldoDecimal, new Decimal128(pending.getMonto())));
        Document updatedCard = new Document("$mergeObjects", List.of("$$tarjeta",
                new Document("saldo", newSaldo)));
        Document updatedCards = new Document("$map", new Document("input", "$tarjetas")
                .append("as", "tarjeta")
                .append("in", new Document("$cond", List.of(cardMatches, updatedCard, "$$tarjeta"))));
        List<Document> pipeline = List.of(
                new Document("$set", new Document("tarjetas", updatedCards)),
                new Document("$set", new Document("recargasAplicadas", new Document("$setUnion", List.of(
                        new Document("$ifNull", List.of("$recargasAplicadas", List.of())),
                        List.of(pending.getOperationId()))))));
        var updated = mongo.getCollection("perfiles_transporte").findOneAndUpdate(
                query, pipeline, new FindOneAndUpdateOptions().returnDocument(ReturnDocument.AFTER));
        if (updated != null) return;

        PerfilTransporte current = perfiles.findByUsuarioId(pending.getUsuarioId())
                .orElseThrow(() -> new IllegalStateException("No existe el perfil de Transporte para acreditar la recarga."));
        if (current.getRecargasAplicadas().contains(pending.getOperationId())) return;
        throw new IllegalStateException("No se encontró la tarjeta destino para acreditar la recarga aprobada.");
    }

    private void asegurarTransaccion(RecargaTarjetaPago pending) {
        Usuario usuario = new Usuario();
        usuario.setId(pending.getUsuarioId());
        usuario.setCorreo(pending.getCorreoPagador());
        Transaccion transaction = new Transaccion(pending.getMonto().doubleValue(),
                pending.getCreadoEn(), "Recarga aprobada de tarjeta " + ocultar(pending.getNumeroTarjeta()), usuario);
        transaction.setId(UUID.nameUUIDFromBytes((pending.getUsuarioId() + ":" + pending.getOperationId())
                .getBytes(StandardCharsets.UTF_8)).toString());
        transaction.setOperationId(pending.getOperationId());
        transaction.setSistemaTransporte(pending.getSistemaTransporte());
        transaction.setCantidadPasajes(pending.getCantidadPasajes());
        transaction.setMetodoPago(pending.getMetodoPago());
        transaction.setTarjetaTranscaribe(ocultar(pending.getNumeroTarjeta()));
        transaction.setIdPagoProveedor(pending.getIdPagoProveedor());
        transaction.setEstadoPago("APROBADO");
        try {
            transacciones.insert(transaction);
        } catch (DuplicateKeyException duplicate) {
            // The deterministic transaction id and compound index make retries safe.
            // Only pay for the verification read when an insert actually collides.
            if (transacciones.findByUsuarioIdAndOperationId(pending.getUsuarioId(), pending.getOperationId()).isEmpty()) {
                throw duplicate;
            }
        }
    }

    private static RecargaTarjetaPago nuevaRecarga(
            Usuario user, SistemaTransporte system, String card, BigDecimal amount,
            Integer passages, String method, String operationId) {
        RecargaTarjetaPago pending = new RecargaTarjetaPago();
        pending.setId(referenciaPago(user.getId(), operationId));
        pending.setUsuarioId(user.getId());
        pending.setOperationId(operationId);
        pending.setNumeroTarjeta(card);
        pending.setSistemaTransporte(system);
        pending.setMonto(amount);
        pending.setCantidadPasajes(passages);
        pending.setMetodoPago(method);
        pending.setCorreoPagador(user.getCorreo());
        pending.setNombrePagador(user.getNombre());
        pending.setEstado("INICIANDO");
        pending.setCreadoEn(LocalDateTime.now());
        pending.setActualizadoEn(LocalDateTime.now());
        return pending;
    }

    private static ResultadoRecarga resultado(RecargaTarjetaPago pending) {
        return new ResultadoRecarga(pending.getOperationId(), pending.getEstado(), pending.getUrlPago());
    }

    private static String referenciaPago(String userId, String operationId) {
        return UUID.nameUUIDFromBytes(("TRANSPORTE:" + userId + ":" + operationId)
                .getBytes(StandardCharsets.UTF_8)).toString();
    }

    private static String ocultar(String card) {
        if (card == null || card.length() <= 4) return "****";
        return "****" + card.substring(card.length() - 4);
    }

    private static void validarSolicitud(
            Usuario user, SistemaTransporte system, String card, BigDecimal amount,
            String method, String operationId) {
        if (user == null || user.getId() == null || !user.isActivo()) {
            throw new IllegalArgumentException("No se encontró una cuenta activa para la recarga.");
        }
        if (system == null || !system.estaDisponible() || card == null || card.isBlank()) {
            throw new IllegalArgumentException("Selecciona una tarjeta de transporte válida.");
        }
        if (amount == null || amount.signum() <= 0 || amount.compareTo(MONTO_MAXIMO) > 0
                || amount.stripTrailingZeros().scale() > 2) {
            throw new IllegalArgumentException("El monto debe estar entre $1 y $1.000.000 COP.");
        }
        if (!"PSE".equals(method) && !"TARJETA_CREDITO_DEBITO".equals(method)) {
            throw new IllegalArgumentException("Selecciona PSE o tarjeta de crédito/débito.");
        }
        validarOperationId(operationId);
    }

    private static String validarOperationId(String operationId) {
        try {
            return UUID.fromString(operationId).toString();
        } catch (RuntimeException exception) {
            throw new IllegalArgumentException("El identificador de la recarga no es válido.");
        }
    }

    private static void validarMismoIntento(
            RecargaTarjetaPago existing, SistemaTransporte system, String card,
            BigDecimal amount, Integer passages, String method) {
        if (existing.getSistemaTransporte() != system || !card.equals(existing.getNumeroTarjeta())
                || existing.getMonto().compareTo(amount) != 0
                || !java.util.Objects.equals(existing.getCantidadPasajes(), passages)
                || !method.equals(existing.getMetodoPago())) {
            throw new IllegalArgumentException("El identificador de recarga ya se usó con otros datos.");
        }
    }

    public record ResultadoRecarga(String operationId, String estado, String urlPago) { }

    public record DetalleRecarga(String operationId, String movimiento, String servicio,
            LocalDateTime fecha, BigDecimal monto, String estado, String metodoPago) { }
}
