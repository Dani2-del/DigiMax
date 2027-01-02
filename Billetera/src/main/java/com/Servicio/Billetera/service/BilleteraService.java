package com.Servicio.Billetera.service;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;
import java.util.UUID;
import java.util.regex.Pattern;

import org.bson.types.ObjectId;
import org.bson.Document;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoOperations;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.aggregation.AggregationExpression;
import org.springframework.data.mongodb.core.aggregation.ConditionalOperators;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;
import org.springframework.scheduling.annotation.Scheduled;

import com.Servicio.Billetera.model.BilleteraUniversal;
import com.Servicio.Billetera.model.DisenoTarjeta;
import com.Servicio.Billetera.model.EstadoTarjeta;
import com.Servicio.Billetera.model.MovimientoBilletera;
import com.Servicio.Billetera.repository.BilleteraUniversalRepository;
import com.Servicio.Billetera.service.PagosClient.ResultadoPago;

@Service
public class BilleteraService {

    private static final Logger LOGGER = LoggerFactory.getLogger(BilleteraService.class);
    private static final int MAX_INTENTOS_NUMERO_TARJETA = 3;
    private static final BigDecimal MONTO_MAXIMO_SIMULADO = new BigDecimal("1000000");
    private static final String TOP_UP_PENDING = "ABONO_PENDIENTE";
    private static final String TOP_UP_REJECTED = "ABONO_RECHAZADO";
    private static final String PAYMENT_INITIATING = "INICIANDO";
    private static final String TRANSFER_PENDING = "TRANSFERENCIA_ENVIADA_PENDIENTE";
    private static final String TRANSFER_SENT = "TRANSFERENCIA_ENVIADA";
    private static final String TRANSFER_REJECTED = "TRANSFERENCIA_ENVIADA_RECHAZADA";
    private static final String TRANSFER_RECEIVED = "TRANSFERENCIA_RECIBIDA";
    private static final Pattern LLAVE_DIGITRANS_PATTERN = Pattern.compile("^[a-z0-9][a-z0-9._]{3,19}$");

    private final BilleteraUniversalRepository billeteras;
    private final MongoOperations mongoOperations;
    private final PagosClient pagosClient;

    public BilleteraService(
            BilleteraUniversalRepository billeteras,
            MongoOperations mongoOperations,
            PagosClient pagosClient) {
        this.billeteras = billeteras;
        this.mongoOperations = mongoOperations;
        this.pagosClient = pagosClient;
    }

    public BilleteraUniversal obtener(String usuarioId) {
        if (usuarioId == null || usuarioId.isBlank()) {
            throw new IllegalArgumentException("Se requiere una identidad válida para obtener la billetera.");
        }
        return buscar(usuarioId).orElseThrow(WalletNotFoundException::new);
    }

    public Optional<BilleteraUniversal> buscar(String usuarioId) {
        if (usuarioId == null || usuarioId.isBlank()) {
            throw new IllegalArgumentException("Se requiere una identidad válida para obtener la billetera.");
        }
        return billeteras.findById(usuarioId)
                .filter(BilleteraUniversal::isActivadaPorUsuario)
                .filter(wallet -> wallet.getEstado() != EstadoTarjeta.DESACTIVADA);
    }

    public ReservaLlaveDigitrans reservarLlaveDigitrans(String usuarioId, String llaveIngresada) {
        String llave = normalizarLlaveDigitrans(llaveIngresada);
        if (llave.length() < 8) {
            throw new IllegalArgumentException("La Llave Digitrans debe tener al menos 8 caracteres.");
        }
        BilleteraUniversal wallet = obtener(usuarioId);
        LocalDateTime ahora = LocalDateTime.now();
        if (wallet.getEstado() != EstadoTarjeta.ACTIVA) {
            throw new IllegalStateException("Activa tu tarjeta para crear una Llave Digitrans.");
        }
        if (wallet.getLlaveDigitransPendiente() != null) {
            throw new IllegalStateException("Ya tienes una llave pendiente de activación. Espera a que termine el proceso.");
        }
        if (llave.equals(wallet.getLlaveDigitrans())) {
            throw new IllegalArgumentException("Esa ya es tu Llave Digitrans actual.");
        }
        LocalDateTime ultimoCambio = wallet.getLlaveDigitransUltimoCambioEn();
        if (ultimoCambio != null && ahora.isBefore(ultimoCambio.plusHours(24))) {
            throw new CambioLlaveNoDisponibleException(ultimoCambio.plusHours(24));
        }
        if (mongoOperations.exists(
                Query.query(Criteria.where("llavesDigitransReservadas").is(llave)),
                BilleteraUniversal.class)) {
            throw new LlaveDigitransOcupadaException(llave, sugerirLlavesDisponibles(llave));
        }

        boolean cambio = wallet.getLlaveDigitrans() != null;
        Criteria puedeReservar = new Criteria().andOperator(
                Criteria.where("_id").is(usuarioId),
                Criteria.where("activadaPorUsuario").is(true),
                Criteria.where("estado").is(EstadoTarjeta.ACTIVA.name()),
                Criteria.where("llaveDigitransPendiente").is(null),
                Criteria.where("llavesDigitransReservadas").ne(llave),
                new Criteria().orOperator(
                        Criteria.where("llaveDigitransUltimoCambioEn").exists(false),
                        Criteria.where("llaveDigitransUltimoCambioEn").is(null),
                        Criteria.where("llaveDigitransUltimoCambioEn").lte(ahora.minusHours(24))));
        Update reserva = new Update()
                .set("llaveDigitransPendiente", llave)
                .set("llaveDigitransSolicitadaEn", ahora)
                .set("llaveDigitransActivaDesde", ahora.plusMinutes(5))
                .addToSet("llavesDigitransReservadas", llave);
        try {
            BilleteraUniversal actualizada = mongoOperations.findAndModify(
                    Query.query(puedeReservar), reserva,
                    FindAndModifyOptions.options().returnNew(true), BilleteraUniversal.class);
            if (actualizada == null) {
                BilleteraUniversal actual = obtener(usuarioId);
                if (actual.getLlaveDigitransPendiente() != null) {
                    throw new IllegalStateException("Ya tienes una llave pendiente de activación. Espera a que termine el proceso.");
                }
                LocalDateTime cambioDisponible = actual.getLlaveDigitransUltimoCambioEn() == null
                        ? null : actual.getLlaveDigitransUltimoCambioEn().plusHours(24);
                if (cambioDisponible != null && ahora.isBefore(cambioDisponible)) {
                    throw new CambioLlaveNoDisponibleException(cambioDisponible);
                }
                throw new IllegalStateException("La tarjeta debe estar activa para reservar una llave.");
            }
        } catch (DuplicateKeyException exception) {
            throw new LlaveDigitransOcupadaException(llave, sugerirLlavesDisponibles(llave));
        }
        return new ReservaLlaveDigitrans(llave, ahora.plusMinutes(5), cambio);
    }

    public boolean puedeCambiarLlaveDigitrans(BilleteraUniversal wallet) {
        return wallet != null && wallet.getLlaveDigitrans() != null
                && wallet.getLlaveDigitransPendiente() == null
                && (wallet.getLlaveDigitransUltimoCambioEn() == null
                || !LocalDateTime.now().isBefore(wallet.getLlaveDigitransUltimoCambioEn().plusHours(24)));
    }

    @Scheduled(fixedDelayString = "${wallet.keys.reconciliation-interval-ms:10000}")
    public void activarLlavesDigitransPendientes() {
        LocalDateTime ahora = LocalDateTime.now();
        List<BilleteraUniversal> pendientes = mongoOperations.find(
                Query.query(Criteria.where("llaveDigitransPendiente").ne(null)
                        .and("llaveDigitransActivaDesde").lte(ahora)),
                BilleteraUniversal.class);
        for (BilleteraUniversal wallet : pendientes) {
            String llavePendiente = wallet.getLlaveDigitransPendiente();
            if (llavePendiente == null) continue;
            Query activacion = Query.query(Criteria.where("_id").is(wallet.getUsuarioId())
                    .and("llaveDigitransPendiente").is(llavePendiente)
                    .and("llaveDigitransActivaDesde").lte(ahora));
            Update activar = new Update()
                    .set("llaveDigitrans", llavePendiente)
                    .set("llaveDigitransActivadaEn", ahora)
                    .set("llaveDigitransUltimoCambioEn", ahora)
                    .unset("llaveDigitransPendiente")
                    .unset("llaveDigitransSolicitadaEn")
                    .unset("llaveDigitransActivaDesde");
            if (wallet.getLlaveDigitrans() != null) {
                activar.set("llaveDigitransAnterior", wallet.getLlaveDigitrans())
                        .set("llaveDigitransAnteriorLiberarEn", ahora.plusHours(24));
            }
            mongoOperations.findAndModify(activacion, activar,
                    FindAndModifyOptions.options().returnNew(true), BilleteraUniversal.class);
        }

        List<BilleteraUniversal> expiradas = mongoOperations.find(
                Query.query(Criteria.where("llaveDigitransAnterior").ne(null)
                        .and("llaveDigitransAnteriorLiberarEn").lte(ahora)),
                BilleteraUniversal.class);
        for (BilleteraUniversal wallet : expiradas) {
            String llaveAnterior = wallet.getLlaveDigitransAnterior();
            if (llaveAnterior == null) continue;
            mongoOperations.updateFirst(
                    Query.query(Criteria.where("_id").is(wallet.getUsuarioId())
                            .and("llaveDigitransAnterior").is(llaveAnterior)
                            .and("llaveDigitransAnteriorLiberarEn").lte(ahora)),
                    new Update().pull("llavesDigitransReservadas", llaveAnterior)
                            .unset("llaveDigitransAnterior")
                            .unset("llaveDigitransAnteriorLiberarEn"),
                    BilleteraUniversal.class);
        }
    }

    private List<String> sugerirLlavesDisponibles(String llaveBase) {
        String prefijo = llaveBase.substring(0, Math.min(llaveBase.length(), 15));
        List<String> sugerencias = new ArrayList<>();
        for (int intento = 0; intento < 30 && sugerencias.size() < 3; intento++) {
            String candidata = prefijo + ThreadLocalRandom.current().nextInt(100, 10000);
            if (!mongoOperations.exists(Query.query(Criteria.where("llavesDigitransReservadas").is(candidata)),
                    BilleteraUniversal.class) && !sugerencias.contains(candidata)) {
                sugerencias.add(candidata);
            }
        }
        return sugerencias;
    }

    private static String normalizarLlaveDigitrans(String valor) {
        if (valor == null) {
            throw new IllegalArgumentException("Escribe la llave que quieres usar.");
        }
        String llave = valor.trim().replaceFirst("^@", "").toLowerCase(java.util.Locale.ROOT);
        if (!LLAVE_DIGITRANS_PATTERN.matcher(llave).matches()) {
            throw new IllegalArgumentException("Usa de 4 a 20 caracteres: letras sin tilde, números, punto o guion bajo; empieza con una letra o número.");
        }
        return llave;
    }

    public BilleteraUniversal crear(String usuarioId) {
        if (usuarioId == null || usuarioId.isBlank()) {
            throw new IllegalArgumentException("Se requiere una identidad válida para emitir la billetera.");
        }
        BilleteraUniversal existing = billeteras.findById(usuarioId).orElse(null);
        if (existing != null) {
            if (existing.getEstado() == EstadoTarjeta.CONGELADA) {
                return existing;
            }
            if (existing.getEstado() == EstadoTarjeta.DESACTIVADA) {
                String newCardNumber = generarNumeroTarjeta();
                BilleteraUniversal reissued = mongoOperations.findAndModify(
                        Query.query(Criteria.where("_id").is(usuarioId)
                                .and("estado").is(EstadoTarjeta.DESACTIVADA.name())
                                .and("tarjetasDesactivadas.saldoTransferido").is(false)),
                        new Update().set("numeroTarjeta", newCardNumber)
                                .set("estado", EstadoTarjeta.ACTIVA)
                                .set("diseno", DisenoTarjeta.OCEANO)
                                .set("activadaPorUsuario", true)
                                .set("tarjetasDesactivadas.$.saldoTransferido", true),
                        FindAndModifyOptions.options().returnNew(true), BilleteraUniversal.class);
                if (reissued != null) {
                    return reissued;
                }
                BilleteraUniversal legacyReissued = mongoOperations.findAndModify(
                        Query.query(Criteria.where("_id").is(usuarioId)
                                .and("estado").is(EstadoTarjeta.DESACTIVADA.name())),
                        new Update().set("numeroTarjeta", newCardNumber)
                                .set("estado", EstadoTarjeta.ACTIVA)
                                .set("diseno", DisenoTarjeta.OCEANO)
                                .set("activadaPorUsuario", true),
                        FindAndModifyOptions.options().returnNew(true), BilleteraUniversal.class);
                if (legacyReissued != null) {
                    return legacyReissued;
                }
                return billeteras.findById(usuarioId).orElseThrow(WalletNotFoundException::new);
            }
            if (!existing.isActivadaPorUsuario()) {
                BilleteraUniversal accepted = mongoOperations.findAndModify(
                        Query.query(Criteria.where("_id").is(usuarioId)
                                .and("activadaPorUsuario").is(false)),
                        new Update().set("activadaPorUsuario", true),
                        FindAndModifyOptions.options().returnNew(true), BilleteraUniversal.class);
                if (accepted != null) {
                    return accepted;
                }
                BilleteraUniversal current = billeteras.findById(usuarioId)
                        .orElseThrow(WalletNotFoundException::new);
                if (current.getEstado() == EstadoTarjeta.DESACTIVADA) {
                    return crear(usuarioId);
                }
                if (!current.isActivadaPorUsuario()) {
                    current.setActivadaPorUsuario(true);
                    return billeteras.save(current);
                }
                return current;
            }
            return existing;
        }
        return crearBilletera(usuarioId);
    }

    public BilleteraUniversal congelar(String usuarioId) {
        obtener(usuarioId);
        BilleteraUniversal wallet = mongoOperations.findAndModify(
                Query.query(Criteria.where("_id").is(usuarioId)
                        .and("estado").nin(EstadoTarjeta.DESACTIVADA.name())),
                new Update().set("estado", EstadoTarjeta.CONGELADA),
                FindAndModifyOptions.options().returnNew(true), BilleteraUniversal.class);
        if (wallet != null) {
            return wallet;
        }
        BilleteraUniversal current = billeteras.findById(usuarioId).orElseThrow(WalletNotFoundException::new);
        if (current.getEstado() == EstadoTarjeta.CONGELADA) {
            return current;
        }
        throw new WalletNotFoundException();
    }

    public BilleteraUniversal descongelar(String usuarioId) {
        obtener(usuarioId);
        BilleteraUniversal wallet = mongoOperations.findAndModify(
                Query.query(Criteria.where("_id").is(usuarioId)
                        .and("estado").is(EstadoTarjeta.CONGELADA.name())),
                new Update().set("estado", EstadoTarjeta.ACTIVA),
                FindAndModifyOptions.options().returnNew(true), BilleteraUniversal.class);
        if (wallet != null) {
            return wallet;
        }
        BilleteraUniversal current = billeteras.findById(usuarioId).orElseThrow(WalletNotFoundException::new);
        if (current.getEstado() == EstadoTarjeta.ACTIVA) {
            return current;
        }
        throw new WalletNotFoundException();
    }

    public BilleteraUniversal desactivar(String usuarioId) {
        obtener(usuarioId);
        BilleteraUniversal deactivated = mongoOperations.findAndModify(
                Query.query(Criteria.where("_id").is(usuarioId)
                        .and("activadaPorUsuario").is(true)
                        .and("estado").nin(EstadoTarjeta.DESACTIVADA.name())),
                new Update().set("estado", EstadoTarjeta.DESACTIVADA),
                FindAndModifyOptions.options().returnNew(true),
                BilleteraUniversal.class);
        if (deactivated == null) {
            throw new WalletNotFoundException();
        }
        BilleteraUniversal.TarjetaDesactivada archived =
                new BilleteraUniversal.TarjetaDesactivada();
        archived.setNumeroTarjeta(deactivated.getNumeroTarjeta());
        archived.setSaldoAlDesactivar(deactivated.getSaldo());
        archived.setDiseno(deactivated.getDiseno());
        archived.setDesactivadaEn(LocalDateTime.now());
        archived.setSaldoTransferido(false);
        BilleteraUniversal archivedWallet = mongoOperations.findAndModify(
                Query.query(Criteria.where("_id").is(usuarioId)
                        .and("estado").is(EstadoTarjeta.DESACTIVADA.name())),
                new Update().push("tarjetasDesactivadas", archived),
                FindAndModifyOptions.options().returnNew(true),
                BilleteraUniversal.class);
        if (archivedWallet == null) {
            throw new IllegalStateException("No se pudo guardar el historial de la tarjeta desactivada.");
        }
        return archivedWallet;
    }

    public BilleteraUniversal cambiarDiseno(String usuarioId, DisenoTarjeta diseno) {
        if (diseno == null) {
            throw new IllegalArgumentException("Selecciona un diseño de tarjeta válido.");
        }
        obtener(usuarioId);
        BilleteraUniversal wallet = mongoOperations.findAndModify(
                Query.query(Criteria.where("_id").is(usuarioId)
                        .and("estado").nin(EstadoTarjeta.DESACTIVADA.name())),
                new Update().set("diseno", diseno),
                FindAndModifyOptions.options().returnNew(true), BilleteraUniversal.class);
        if (wallet == null) {
            throw new WalletNotFoundException();
        }
        return wallet;
    }

    public ArchivedCardPage tarjetasDesactivadasAdmin(int page, int pageSize) {
        int safePage = Math.max(0, page);
        int safePageSize = Math.max(1, pageSize);
        Aggregation aggregation = Aggregation.newAggregation(
                BilleteraUniversal.class,
                Aggregation.unwind("tarjetasDesactivadas"),
                Aggregation.sort(Sort.by(Sort.Direction.DESC, "tarjetasDesactivadas.desactivadaEn")
                        .and(Sort.by(Sort.Direction.ASC, "_id"))
                        .and(Sort.by(Sort.Direction.ASC, "tarjetasDesactivadas.numeroTarjeta"))),
                Aggregation.skip((long) safePage * safePageSize),
                Aggregation.limit((long) safePageSize + 1),
                Aggregation.project()
                        .and("_id").as("usuarioId")
                        .and("tarjetasDesactivadas.numeroTarjeta").as("numeroTarjeta")
                        .and("tarjetasDesactivadas.saldoAlDesactivar").as("saldoAlDesactivar")
                        .and("tarjetasDesactivadas.diseno").as("diseno")
                        .and("tarjetasDesactivadas.desactivadaEn").as("desactivadaEn")
                        .and("tarjetasDesactivadas.saldoTransferido").as("saldoTransferido"));
        List<TarjetaDesactivadaAdmin> results = mongoOperations.aggregate(
                aggregation, BilleteraUniversal.class, TarjetaDesactivadaAdmin.class).getMappedResults();
        boolean hasNext = results.size() > safePageSize;
        List<TarjetaDesactivadaAdmin> cards = hasNext
                ? List.copyOf(results.subList(0, safePageSize))
                : results;
        return new ArchivedCardPage(cards, safePage, safePage > 0, hasNext);
    }

    public List<BilleteraUniversal> billeterasAdministrativas() {
        return billeteras.findAll().stream()
                .sorted(Comparator.comparing(BilleteraUniversal::getUsuarioId,
                        Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();
    }

    public long totalCuentasAdministrativas() {
        return mongoOperations.count(new Query(), BilleteraUniversal.class);
    }

    public List<String> idsCuentasAdministrativas(BigDecimal saldoDesde, BigDecimal saldoHasta) {
        Query query = walletBalanceQuery(saldoDesde, saldoHasta);
        return mongoOperations.findDistinct(query, "_id", BilleteraUniversal.class, Object.class).stream()
                .map(id -> id instanceof ObjectId objectId ? objectId.toHexString() : id.toString())
                .toList();
    }

    public List<BilleteraUniversal> buscarCuentasAdministrativas(
            String buscar, List<String> usuarioIds,
            BigDecimal saldoDesde, BigDecimal saldoHasta, int limit) {
        List<Criteria> filters = new ArrayList<>();
        if (saldoDesde != null || saldoHasta != null) {
            Criteria balance = Criteria.where("saldo");
            if (saldoDesde != null) {
                balance.gte(saldoDesde);
            }
            if (saldoHasta != null) {
                balance.lte(saldoHasta);
            }
            filters.add(balance);
        }
        if (buscar != null && !buscar.isBlank()) {
            Pattern searchPattern = Pattern.compile(
                    Pattern.quote(buscar.trim()), Pattern.CASE_INSENSITIVE);
            List<Criteria> searchFilters = new ArrayList<>(List.of(
                    Criteria.where("_id").regex(searchPattern),
                    Criteria.where("numeroTarjeta").regex(searchPattern)));
            if (usuarioIds != null && !usuarioIds.isEmpty()) {
                searchFilters.add(Criteria.where("_id").in(usuarioIds));
            }
            filters.add(new Criteria().orOperator(searchFilters.toArray(Criteria[]::new)));
        } else if (usuarioIds != null && !usuarioIds.isEmpty()) {
            filters.add(Criteria.where("_id").in(usuarioIds));
        }
        Criteria criteria = filters.isEmpty()
                ? new Criteria()
                : new Criteria().andOperator(filters.toArray(Criteria[]::new));
        Query query = Query.query(criteria)
                .with(Sort.by(Sort.Direction.DESC, "_id"))
                .limit(Math.max(1, limit));
        query.fields().exclude("movimientos").exclude("tarjetas_desactivadas");
        return mongoOperations.find(query, BilleteraUniversal.class);
    }

    private static Query walletBalanceQuery(BigDecimal saldoDesde, BigDecimal saldoHasta) {
        if (saldoDesde == null && saldoHasta == null) {
            return new Query();
        }
        Criteria balance = Criteria.where("saldo");
        if (saldoDesde != null) {
            balance.gte(saldoDesde);
        }
        if (saldoHasta != null) {
            balance.lte(saldoHasta);
        }
        return Query.query(balance);
    }

    public DashboardSummary dashboardSummary() {
        AggregationExpression activeCards = ConditionalOperators.when(
                Criteria.where("activadaPorUsuario").is(true).and("estado").is(EstadoTarjeta.ACTIVA))
                .then(1).otherwise(0);
        AggregationExpression frozenCards = ConditionalOperators.when(
                Criteria.where("activadaPorUsuario").is(true).and("estado").is(EstadoTarjeta.CONGELADA))
                .then(1).otherwise(0);
        AggregationExpression activeBalance = ConditionalOperators.when(
                Criteria.where("activadaPorUsuario").is(true)
                        .and("estado").ne(EstadoTarjeta.DESACTIVADA))
                .thenValueOf("saldo").otherwise(BigDecimal.ZERO);
        Aggregation aggregation = Aggregation.newAggregation(
                BilleteraUniversal.class,
                Aggregation.group()
                        .count().as("totalCuentas")
                        .sum(activeCards).as("tarjetasActivas")
                        .sum(frozenCards).as("tarjetasCongeladas")
                        .sum(activeBalance).as("saldoAdministrado"));
        DashboardSummary summary = mongoOperations.aggregate(
                aggregation, BilleteraUniversal.class, DashboardSummary.class).getUniqueMappedResult();
        return summary == null
                ? new DashboardSummary(0, 0, 0, BigDecimal.ZERO)
                : summary;
    }

    public MovementPage movimientosAdministrativos(
            String tipo, String servicio, LocalDate desde, LocalDate hasta,
            String buscar, List<String> usuarioIds, int page, int pageSize) {
        List<Criteria> filters = new ArrayList<>();
        if (tipo != null && !tipo.isBlank()) {
            filters.add(Criteria.where("movimientos.tipo").is(tipo));
        }
        if (servicio != null && !servicio.isBlank()) {
            filters.add(serviceCriteria(servicio));
        }
        if (desde != null || hasta != null) {
            Criteria dateCriteria = Criteria.where("movimientos.fecha");
            if (desde != null) {
                dateCriteria.gte(desde.atStartOfDay());
            }
            if (hasta != null) {
                dateCriteria.lt(hasta.plusDays(1).atStartOfDay());
            }
            filters.add(dateCriteria);
        }
        if (buscar != null && !buscar.isBlank()) {
            Pattern searchPattern = Pattern.compile(
                    Pattern.quote(buscar.trim()), Pattern.CASE_INSENSITIVE);
            List<Criteria> searchFilters = new ArrayList<>(List.of(
                    Criteria.where("_id").regex(searchPattern),
                    Criteria.where("movimientos.operacionId").regex(searchPattern),
                    Criteria.where("movimientos.tipo").regex(searchPattern),
                    Criteria.where("movimientos.descripcion").regex(searchPattern),
                    Criteria.where("movimientos.servicio").regex(searchPattern)));
            if (usuarioIds != null && !usuarioIds.isEmpty()) {
                searchFilters.add(Criteria.where("_id").in(usuarioIds));
            }
            filters.add(new Criteria().orOperator(searchFilters.toArray(Criteria[]::new)));
        }
        Criteria criteria = filters.isEmpty()
                ? new Criteria()
                : new Criteria().andOperator(filters.toArray(Criteria[]::new));

        boolean unfiltered = filters.isEmpty();
        Aggregation countAggregation = unfiltered
                ? Aggregation.newAggregation(
                        BilleteraUniversal.class,
                        rawStage(new Document("$project", new Document("movementCount",
                                new Document("$size", new Document("$ifNull",
                                        List.of("$movimientos", List.of())))))),
                        Aggregation.group().sum("movementCount").as("total"))
                : Aggregation.newAggregation(
                        BilleteraUniversal.class,
                        Aggregation.match(criteria),
                        Aggregation.unwind("movimientos"),
                        Aggregation.match(criteria),
                        Aggregation.count().as("total"));
        MovementCount count = mongoOperations.aggregate(
                countAggregation, BilleteraUniversal.class, MovementCount.class).getUniqueMappedResult();
        long total = count == null ? 0 : count.total();

        int safePage = Math.max(0, page);
        int safePageSize = Math.max(1, pageSize);
        int totalPages = (int) Math.ceil((double) total / safePageSize);
        int pageIndex = Math.min(safePage, Math.max(0, totalPages - 1));
        Aggregation pageAggregation = unfiltered
                ? Aggregation.newAggregation(
                        BilleteraUniversal.class,
                        Aggregation.unwind("movimientos"),
                        Aggregation.sort(Sort.by(Sort.Direction.DESC, "movimientos.fecha")
                                .and(Sort.by(Sort.Direction.ASC, "_id"))
                                .and(Sort.by(Sort.Direction.ASC, "movimientos.operacionId"))),
                        Aggregation.skip((long) pageIndex * safePageSize),
                        Aggregation.limit(safePageSize),
                        Aggregation.project().and("_id").as("userId").and("movimientos").as("movement"))
                : Aggregation.newAggregation(
                        BilleteraUniversal.class,
                        Aggregation.match(criteria),
                        Aggregation.unwind("movimientos"),
                        Aggregation.match(criteria),
                        Aggregation.sort(Sort.by(Sort.Direction.DESC, "movimientos.fecha")
                                .and(Sort.by(Sort.Direction.ASC, "_id"))
                                .and(Sort.by(Sort.Direction.ASC, "movimientos.operacionId"))),
                        Aggregation.skip((long) pageIndex * safePageSize),
                        Aggregation.limit(safePageSize),
                        Aggregation.project().and("_id").as("userId").and("movimientos").as("movement"));
        List<MovementDocument> movements = mongoOperations.aggregate(
                pageAggregation, BilleteraUniversal.class, MovementDocument.class).getMappedResults();
        return new MovementPage(total, pageIndex, movements);
    }

    private static org.springframework.data.mongodb.core.aggregation.AggregationOperation rawStage(
            Document stage) {
        return context -> stage;
    }

    public List<String> tiposMovimientoAdministrativos() {
        return List.of("ABONO", "ABONO_PENDIENTE", "ABONO_RECHAZADO", "AJUSTE_ADMIN",
                "CAMBIO_ESTADO", "CONSUMO", "RETIRO_ADMIN");
    }

    public List<String> serviciosMovimientoAdministrativos() {
        return List.of("Billetera", "Otros", "Paquetes y recargas", "Soporte Billetera",
                "Transcaribe", "Transmetro", "TransMilenio", "Transporte");
    }

    private static Criteria serviceCriteria(String service) {
        Criteria storedService = Criteria.where("movimientos.servicio").is(service);
        Criteria missingService = new Criteria().orOperator(
                Criteria.where("movimientos.servicio").is(null),
                Criteria.where("movimientos.servicio").is(""));
        Criteria fallback = switch (service) {
            case "Transcaribe" -> descriptionContains("transcaribe");
            case "TransMilenio" -> descriptionContains("transmilenio");
            case "Transmetro" -> descriptionContains("transmetro");
            case "Paquetes y recargas" -> descriptionContains("paquete");
            case "Transporte" -> allOf(
                    descriptionContains("pasaje"),
                    descriptionExcludes("transcaribe"),
                    descriptionExcludes("transmilenio"),
                    descriptionExcludes("transmetro"),
                    descriptionExcludes("paquete"));
            case "Billetera" -> Criteria.where("movimientos.tipo")
                    .in("ABONO", "ABONO_PENDIENTE", "ABONO_RECHAZADO");
            case "Soporte Billetera" -> Criteria.where("movimientos.tipo")
                    .in("AJUSTE_ADMIN", "RETIRO_ADMIN", "CAMBIO_ESTADO");
            case "Otros" -> allOf(
                    descriptionExcludes("transcaribe"),
                    descriptionExcludes("transmilenio"),
                    descriptionExcludes("transmetro"),
                    descriptionExcludes("paquete"),
                    descriptionExcludes("pasaje"),
                    Criteria.where("movimientos.tipo")
                            .nin("ABONO", "ABONO_PENDIENTE", "ABONO_RECHAZADO",
                                    "AJUSTE_ADMIN", "RETIRO_ADMIN", "CAMBIO_ESTADO"));
            default -> null;
        };
        if (fallback == null) {
            return storedService;
        }
        return new Criteria().orOperator(
                storedService,
                new Criteria().andOperator(missingService, fallback));
    }

    private static Criteria descriptionContains(String value) {
        return Criteria.where("movimientos.descripcion")
                .regex(Pattern.compile(Pattern.quote(value), Pattern.CASE_INSENSITIVE));
    }

    private static Criteria descriptionExcludes(String value) {
        return Criteria.where("movimientos.descripcion")
                .not().regex(Pattern.compile(Pattern.quote(value), Pattern.CASE_INSENSITIVE));
    }

    private static Criteria allOf(Criteria... criteria) {
        return new Criteria().andOperator(criteria);
    }

    public record MovementPage(long total, int pageIndex, List<MovementDocument> movements) {
    }

    public record MovementDocument(String userId, MovimientoBilletera movement) {
    }

    public record MovementCount(long total) {
    }

    public BilleteraUniversal billeteraAdministrativa(String usuarioId) {
        if (usuarioId == null || usuarioId.isBlank()) {
            throw new IllegalArgumentException("Se requiere una identidad válida para consultar la billetera.");
        }
        return billeteras.findById(usuarioId).orElseThrow(WalletNotFoundException::new);
    }

    public BilleteraUniversal ajustarSaldoAdministrativamente(
            String usuarioId, String actor, BigDecimal monto, boolean abonar,
            String motivo, String operacionId) {
        if (monto == null || monto.stripTrailingZeros().scale() > 2
                || monto.compareTo(BigDecimal.ZERO) <= 0
                || monto.compareTo(MONTO_MAXIMO_SIMULADO) > 0) {
            throw new IllegalArgumentException(
                    "El monto debe ser mayor que cero, tener máximo dos decimales y no superar $1.000.000 COP.");
        }
        String safeReason = validarMotivo(motivo);
        String operationKey = validarOperacionId(operacionId);
        BilleteraUniversal initial = billeteras.findById(usuarioId)
                .filter(BilleteraUniversal::isActivadaPorUsuario)
                .filter(wallet -> wallet.getEstado() != EstadoTarjeta.DESACTIVADA)
                .orElseThrow(WalletNotFoundException::new);
        String type = abonar ? "AJUSTE_ADMIN" : "RETIRO_ADMIN";
        MovimientoBilletera movement = new MovimientoBilletera(operationKey, type,
                "Ajuste por " + actor + ": " + safeReason, monto, LocalDateTime.now());
        movement.setServicio("Soporte Billetera");
        Criteria criteria = Criteria.where("_id").is(usuarioId)
                .and("activadaPorUsuario").is(true)
                .and("movimientos.operacionId").ne(operationKey)
                .and("estado").nin(EstadoTarjeta.DESACTIVADA.name());
        if (!abonar) {
            criteria.and("saldo").gte(monto);
        }
        Update update = new Update()
                .inc("saldo", abonar ? monto : monto.negate())
                .push("movimientos").atPosition(0).each(movement);
        BilleteraUniversal updated = mongoOperations.findAndModify(
                Query.query(criteria), update, FindAndModifyOptions.options().returnNew(true),
                BilleteraUniversal.class);
        if (updated != null) {
            return updated;
        }

        BilleteraUniversal current = billeteras.findById(usuarioId)
                .orElseThrow(WalletNotFoundException::new);
        if (current.getEstado() == EstadoTarjeta.DESACTIVADA || !current.isActivadaPorUsuario()) {
            throw new WalletNotFoundException();
        }
        MovimientoBilletera previous = current.getMovimientos().stream()
                .filter(item -> operationKey.equals(item.getOperacionId()))
                .findFirst().orElse(null);
        if (previous != null) {
            if (previous.getMonto().compareTo(monto) != 0 || !type.equals(previous.getTipo())
                    || !movement.getDescripcion().equals(previous.getDescripcion())) {
                throw new IllegalArgumentException("El identificador de operación ya se usó con otros datos.");
            }
            return current;
        }
        if (!abonar && current.getSaldo().compareTo(monto) < 0) {
            throw new SaldoInsuficienteException();
        }
        throw new IllegalStateException("No se pudo aplicar el ajuste administrativo.");
    }

    public BilleteraUniversal cambiarEstadoAdministrativamente(
            String usuarioId, EstadoTarjeta estado, String actor, String motivo) {
        if (estado != EstadoTarjeta.ACTIVA && estado != EstadoTarjeta.CONGELADA) {
            throw new IllegalArgumentException("El estado solicitado no está disponible para soporte.");
        }
        String safeReason = validarMotivo(motivo);
        BilleteraUniversal initial = billeteras.findById(usuarioId)
                .filter(BilleteraUniversal::isActivadaPorUsuario)
                .orElseThrow(WalletNotFoundException::new);
        if (initial.getEstado() == EstadoTarjeta.DESACTIVADA) {
            throw new WalletNotFoundException();
        }
        if (initial.getEstado() == estado) {
            return initial;
        }
        MovimientoBilletera movement = new MovimientoBilletera(
                UUID.randomUUID().toString(), "CAMBIO_ESTADO",
                "Estado cambiado a " + estado + " por " + actor + ": " + safeReason,
                BigDecimal.ZERO, LocalDateTime.now());
        movement.setServicio("Soporte Billetera");
        BilleteraUniversal updated = mongoOperations.findAndModify(
                Query.query(Criteria.where("_id").is(usuarioId)
                        .and("activadaPorUsuario").is(true)
                        .and("estado").nin(EstadoTarjeta.DESACTIVADA.name(), estado.name())),
                new Update().set("estado", estado)
                        .push("movimientos").atPosition(0).each(movement),
                FindAndModifyOptions.options().returnNew(true), BilleteraUniversal.class);
        if (updated != null) {
            return updated;
        }
        BilleteraUniversal current = billeteras.findById(usuarioId)
                .orElseThrow(WalletNotFoundException::new);
        if (current.getEstado() == estado) {
            return current;
        }
        throw new WalletNotFoundException();
    }

    public BilleteraUniversal iniciarCargaSimulada(
            String usuarioId,
            String correo,
            BigDecimal monto,
            String operacionId,
            String metodoPago) {
        validarMovimiento(monto, operacionId);
        validarMontoCarga(monto);
        String payer = validarCorreoPagador(correo);
        String method = validarMetodoPago(metodoPago);
        BilleteraUniversal wallet = obtener(usuarioId);
        if (wallet.getEstado() == EstadoTarjeta.CONGELADA) {
            throw new WalletFrozenException();
        }

        MovimientoBilletera previous = movimiento(wallet, operacionId);
        if (previous != null) {
            validarCargaExistente(previous, monto, method);
            return TOP_UP_PENDING.equals(previous.getTipo())
                    ? procesarPagoCarga(usuarioId, previous, payer)
                    : wallet;
        }

        MovimientoBilletera pending = new MovimientoBilletera(
                operacionId.trim(), TOP_UP_PENDING, descripcionCarga(method), monto, LocalDateTime.now());
        pending.setServicio("Billetera");
        pending.setEstadoPago(PAYMENT_INITIATING);
        pending.setMetodoPago(method);
        pending.setCorreoPagador(payer);
        Criteria criteria = Criteria.where("_id").is(usuarioId)
                .and("activadaPorUsuario").is(true)
                .and("movimientos.operacionId").ne(pending.getOperacionId())
                .and("estado").is(EstadoTarjeta.ACTIVA.name());
        BilleteraUniversal reserved = mongoOperations.findAndModify(
                Query.query(criteria),
                new Update().push("movimientos")
                        .atPosition(0).each(pending),
                FindAndModifyOptions.options().returnNew(true),
                BilleteraUniversal.class);
        if (reserved == null) {
            BilleteraUniversal current = billeteras.findById(usuarioId)
                    .orElseThrow(WalletNotFoundException::new);
            if (current.getEstado() == EstadoTarjeta.CONGELADA) {
                throw new WalletFrozenException();
            }
            MovimientoBilletera existing = movimiento(current, operacionId);
            if (existing == null) {
                throw new IllegalStateException("No se pudo reservar la carga de saldo.");
            }
            validarCargaExistente(existing, monto, method);
            return TOP_UP_PENDING.equals(existing.getTipo())
                    ? procesarPagoCarga(usuarioId, existing, payer)
                    : current;
        }
        return procesarPagoCarga(usuarioId, pending, payer);
    }

    public DestinatarioDigitrans buscarDestinatarioDigitrans(String llaveIngresada) {
        String llave = normalizarLlaveDigitrans(llaveIngresada);
        BilleteraUniversal wallet = mongoOperations.findOne(
                Query.query(Criteria.where("llaveDigitrans").is(llave)), BilleteraUniversal.class);
        if (wallet == null || !wallet.isActivadaPorUsuario()
                || wallet.getEstado() == EstadoTarjeta.DESACTIVADA) {
            throw new DestinatarioDigitransNoEncontradoException();
        }
        return new DestinatarioDigitrans(wallet.getUsuarioId(), llave);
    }

    public BilleteraUniversal enviarDigitrans(
            String remitenteId,
            String remitenteCorreo,
            String llaveIngresada,
            String destinatarioIdEsperado,
            BigDecimal monto,
            String operacionId,
            String concepto) {
        validarMovimiento(monto, operacionId);
        validarMontoCarga(monto);
        String operationKey = validarOperacionId(operacionId);
        try {
            if (!UUID.fromString(operationKey).toString().equalsIgnoreCase(operationKey)) {
                throw new IllegalArgumentException("El identificador de transferencia no es válido.");
            }
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("El identificador de transferencia no es válido.");
        }
        String correo = validarCorreoPagador(remitenteCorreo);
        String llave = normalizarLlaveDigitrans(llaveIngresada);
        String conceptoSeguro = concepto == null ? "" : concepto.trim();
        if (conceptoSeguro.length() > 120) {
            throw new IllegalArgumentException("El concepto no puede superar 120 caracteres.");
        }
        pagosClient.validarConfiguracion();

        BilleteraUniversal remitente = obtener(remitenteId);
        if (remitente.getEstado() == EstadoTarjeta.CONGELADA) {
            throw new WalletFrozenException();
        }
        MovimientoBilletera anterior = movimiento(remitente, operationKey);
        if (anterior != null) {
            validarTransferenciaExistente(anterior, monto, llave, destinatarioIdEsperado);
            return TRANSFER_PENDING.equals(anterior.getTipo())
                    ? procesarTransferencia(remitenteId, anterior) : remitente;
        }

        DestinatarioDigitrans destinatario = buscarDestinatarioDigitrans(llave);
        if (destinatario.usuarioId().equals(remitenteId)) {
            throw new IllegalArgumentException("No puedes enviarte dinero a tu propia Billetera.");
        }
        if (!destinatario.usuarioId().equals(destinatarioIdEsperado)) {
            throw new IllegalArgumentException("La llave cambiÃ³ de titular. Busca de nuevo al destinatario.");
        }

        String descripcion = "EnvÃ­o a @" + llave
                + (conceptoSeguro.isBlank() ? "" : " Â· " + conceptoSeguro);
        MovimientoBilletera pending = new MovimientoBilletera(
                operationKey, TRANSFER_PENDING, descripcion, monto, LocalDateTime.now());
        pending.setServicio("Billetera");
        pending.setEstadoPago(PAYMENT_INITIATING);
        pending.setCorreoPagador(correo);
        pending.setContraparteId(destinatario.usuarioId());
        pending.setLlaveContraparte(llave);

        Criteria reserveCriteria = Criteria.where("_id").is(remitenteId)
                .and("activadaPorUsuario").is(true)
                .and("estado").is(EstadoTarjeta.ACTIVA.name())
                .and("movimientos.operacionId").ne(pending.getOperacionId())
                .and("saldo").gte(monto);
        BilleteraUniversal reserved = mongoOperations.findAndModify(
                Query.query(reserveCriteria),
                new Update().inc("saldo", monto.negate())
                        .push("movimientos").atPosition(0).each(pending),
                FindAndModifyOptions.options().returnNew(true), BilleteraUniversal.class);
        if (reserved == null) {
            BilleteraUniversal current = billeteras.findById(remitenteId)
                    .orElseThrow(WalletNotFoundException::new);
            MovimientoBilletera raced = movimiento(current, pending.getOperacionId());
            if (raced != null) {
                validarTransferenciaExistente(raced, monto, llave, destinatarioIdEsperado);
                return TRANSFER_PENDING.equals(raced.getTipo())
                        ? procesarTransferencia(remitenteId, raced) : current;
            }
            if (current.getEstado() == EstadoTarjeta.CONGELADA) {
                throw new WalletFrozenException();
            }
            throw new SaldoInsuficienteException();
        }
        return procesarTransferencia(remitenteId, pending);
    }

    public BilleteraUniversal revisarTransferencia(String remitenteId, String operacionId) {
        String operationKey = validarOperacionId(operacionId);
        BilleteraUniversal wallet = obtener(remitenteId);
        MovimientoBilletera movement = movimiento(wallet, operationKey);
        if (movement == null || !(TRANSFER_PENDING.equals(movement.getTipo())
                || TRANSFER_SENT.equals(movement.getTipo())
                || TRANSFER_REJECTED.equals(movement.getTipo()))) {
            throw new IllegalArgumentException("No se encontrÃ³ esa transferencia.");
        }
        return TRANSFER_PENDING.equals(movement.getTipo())
                ? procesarTransferencia(remitenteId, movement) : wallet;
    }

    @Scheduled(fixedDelayString = "${wallet.payments.reconciliation-interval-ms:15000}",
            initialDelayString = "${wallet.payments.reconciliation-initial-delay-ms:15000}")
    public void revisarTransferenciasPendientes() {
        LocalDateTime eligibleSince = LocalDateTime.now().minusSeconds(10);
        Query query = Query.query(Criteria.where("movimientos").elemMatch(
                Criteria.where("tipo").is(TRANSFER_PENDING).and("fecha").lte(eligibleSince)));
        for (BilleteraUniversal wallet : mongoOperations.find(query, BilleteraUniversal.class)) {
            for (MovimientoBilletera movement : wallet.getMovimientos()) {
                if (!TRANSFER_PENDING.equals(movement.getTipo()) || movement.getFecha() == null
                        || movement.getFecha().isAfter(eligibleSince)) {
                    continue;
                }
                try {
                    procesarTransferencia(wallet.getUsuarioId(), movement);
                } catch (RuntimeException exception) {
                    LOGGER.warn("No se pudo conciliar transferencia operationId={}, error={}; se reintentarÃ¡.",
                            movement.getOperacionId(), exception.getMessage());
                }
            }
        }
    }

    @Scheduled(fixedDelayString = "${wallet.payments.reconciliation-interval-ms:15000}",
            initialDelayString = "${wallet.payments.reconciliation-initial-delay-ms:15000}")
    public void revisarCargasPendientesVencidas() {
        LocalDateTime eligibleSince = LocalDateTime.now().minusSeconds(10);
        Query query = Query.query(Criteria.where("movimientos").elemMatch(
                        Criteria.where("tipo").is(TOP_UP_PENDING)
                                .and("fecha").lte(eligibleSince)));
        for (BilleteraUniversal wallet : mongoOperations.find(query, BilleteraUniversal.class)) {
            for (MovimientoBilletera movement : wallet.getMovimientos()) {
                if (!TOP_UP_PENDING.equals(movement.getTipo())
                        || movement.getFecha() == null
                        || movement.getFecha().isAfter(eligibleSince)) {
                    continue;
                }
                try {
                    procesarPagoCarga(wallet.getUsuarioId(), movement, "");
                } catch (RuntimeException exception) {
                    LOGGER.warn("No se pudo conciliar la carga pendiente operationId={}, error={}; se reintentará.",
                            movement.getOperacionId(), exception.getMessage());
                }
            }
        }
    }

    public BilleteraUniversal revisarCarga(String usuarioId, String operacionId, String correo) {
        String operationKey = validarOperacionId(operacionId);
        String payer = validarCorreoPagador(correo);
        BilleteraUniversal wallet = obtener(usuarioId);
        MovimientoBilletera movement = movimiento(wallet, operationKey);
        if (movement == null) {
            throw new IllegalArgumentException("No se encontró esa carga de saldo.");
        }
        if (!TOP_UP_PENDING.equals(movement.getTipo())) {
            return wallet;
        }
        return procesarPagoCarga(usuarioId, movement, payer);
    }

    public BilleteraUniversal debitar(
            String usuarioId, BigDecimal monto, String operacionId, String descripcion) {
        validarMovimiento(monto, operacionId);
        String servicio = new MovimientoBilletera(null, "CONSUMO", descripcion, monto, null).getServicio();
        return aplicarMovimiento(usuarioId, monto, operacionId, "CONSUMO", descripcion, servicio, true);
    }

    public List<MovimientoBilletera> historial(String usuarioId) {
        return obtener(usuarioId).getMovimientos().stream()
                .sorted(Comparator.comparing(MovimientoBilletera::getFecha,
                        Comparator.nullsLast(Comparator.reverseOrder())))
                .toList();
    }

    private BilleteraUniversal crearBilletera(String usuarioId) {
        for (int attempt = 0; attempt < MAX_INTENTOS_NUMERO_TARJETA; attempt++) {
            BilleteraUniversal wallet = new BilleteraUniversal();
            wallet.setUsuarioId(usuarioId);
            wallet.setActivadaPorUsuario(true);
            wallet.setNumeroTarjeta(generarNumeroTarjeta());
            try {
                return billeteras.insert(wallet);
            } catch (DuplicateKeyException exception) {
                var existing = billeteras.findById(usuarioId);
                if (existing.isPresent()) {
                    BilleteraUniversal walletExists = existing.get();
                    if (walletExists.getEstado() == EstadoTarjeta.DESACTIVADA) {
                        return crear(usuarioId);
                    }
                    if (!walletExists.isActivadaPorUsuario()) {
                        walletExists.setActivadaPorUsuario(true);
                        return billeteras.save(walletExists);
                    }
                    return walletExists;
                }
                if (attempt + 1 == MAX_INTENTOS_NUMERO_TARJETA) {
                    throw exception;
                }
            }
        }
        throw new IllegalStateException("No se pudo emitir la tarjeta universal.");
    }

    private BilleteraUniversal aplicarMovimiento(
            String usuarioId, BigDecimal monto, String operacionId,
            String tipo, String descripcion, String servicio, boolean debito) {
        BilleteraUniversal wallet = obtener(usuarioId);
        if (debito && wallet.getEstado() == EstadoTarjeta.CONGELADA) {
            throw new WalletFrozenException();
        }
        String safeDescription = descripcion == null || descripcion.isBlank()
                ? (debito ? "Consumo simulado" : "Abono simulado")
                : descripcion.trim();
        MovimientoBilletera movement = new MovimientoBilletera(
                operacionId.trim(), tipo, safeDescription, monto, LocalDateTime.now());
        movement.setServicio(servicio);

        Criteria criteria = Criteria.where("_id").is(usuarioId)
                .and("movimientos.operacionId").ne(movement.getOperacionId());
        if (debito) {
            criteria.and("estado").nin(
                    EstadoTarjeta.CONGELADA.name(), EstadoTarjeta.DESACTIVADA.name());
            criteria.and("saldo").gte(monto);
        } else {
            criteria.and("estado").ne(EstadoTarjeta.DESACTIVADA.name());
        }
        Update update = new Update()
                .inc("saldo", debito ? monto.negate() : monto)
                .push("movimientos").atPosition(0).each(movement);
        BilleteraUniversal updated = mongoOperations.findAndModify(
                Query.query(criteria),
                update,
                FindAndModifyOptions.options().returnNew(true),
                BilleteraUniversal.class);
        if (updated != null) {
            return updated;
        }

        BilleteraUniversal current = billeteras.findById(usuarioId).orElse(wallet);
        if (debito && current.getEstado() == EstadoTarjeta.CONGELADA) {
            throw new WalletFrozenException();
        }
        if (current.getEstado() == EstadoTarjeta.DESACTIVADA) {
            throw new WalletNotFoundException();
        }
        MovimientoBilletera previous = current.getMovimientos().stream()
                .filter(item -> movement.getOperacionId().equals(item.getOperacionId()))
                .findFirst()
                .orElse(null);
        if (previous != null) {
            if (previous.getMonto().compareTo(monto) != 0 || !tipo.equals(previous.getTipo())
                    || !safeDescription.equals(previous.getDescripcion())) {
                throw new IllegalArgumentException("El identificador de operación ya se usó con otros datos.");
            }
            return current;
        }
        if (debito) {
            throw new SaldoInsuficienteException();
        }
        throw new IllegalStateException("No se pudo actualizar el saldo de la tarjeta universal.");
    }

    private BilleteraUniversal procesarPagoCarga(
            String usuarioId, MovimientoBilletera movement, String correo) {
        ResultadoPago payment;
        if (movement.getIdPagoProveedor() == null
                || movement.getIdPagoProveedor().isBlank()) {
            payment = iniciarPagoRecuperado(usuarioId, movement, correo);
        } else {
            try {
                payment = pagosClient.consultar(movement.getIdPagoProveedor());
            } catch (org.springframework.web.client.RestClientResponseException exception) {
                if (exception.getStatusCode().value() != 404) {
                    throw exception;
                }
                payment = iniciarPagoRecuperado(usuarioId, movement, correo);
            }
        }
        return aplicarResultadoPago(usuarioId, movement, payment);
    }

    private BilleteraUniversal procesarTransferencia(
            String remitenteId, MovimientoBilletera movement) {
        ResultadoPago payment;
        try {
            if (movement.getIdPagoProveedor() == null || movement.getIdPagoProveedor().isBlank()) {
                payment = iniciarPagoTransferencia(remitenteId, movement);
            } else {
                try {
                    payment = pagosClient.consultar(movement.getIdPagoProveedor());
                } catch (org.springframework.web.client.RestClientResponseException exception) {
                    if (exception.getStatusCode().value() != 404) {
                        throw exception;
                    }
                    payment = iniciarPagoTransferencia(remitenteId, movement);
                }
            }
        } catch (org.springframework.web.client.RestClientException exception) {
            LOGGER.warn("Pagos no respondiÃ³ para transferencia operationId={}, error={}; los fondos siguen reservados.",
                    movement.getOperacionId(), exception.getMessage());
            return billeteras.findById(remitenteId).orElseThrow(WalletNotFoundException::new);
        }
        return aplicarResultadoTransferencia(remitenteId, movement, payment);
    }

    private ResultadoPago iniciarPagoTransferencia(String remitenteId, MovimientoBilletera movement) {
        String correo = validarCorreoPagador(movement.getCorreoPagador());
        return pagosClient.iniciar(
                referenciaTransferencia(remitenteId, movement.getOperacionId()),
                movement.getMonto(),
                "Transferencia DigiTrans a @" + movement.getLlaveContraparte(),
                correo);
    }

    private BilleteraUniversal aplicarResultadoTransferencia(
            String remitenteId, MovimientoBilletera movement, ResultadoPago payment) {
        String state = payment.estado();
        if ("PENDIENTE".equals(state)) {
            BilleteraUniversal updated = mongoOperations.findAndModify(
                    Query.query(Criteria.where("_id").is(remitenteId)
                            .and("movimientos").elemMatch(Criteria.where("operacionId")
                                    .is(movement.getOperacionId()).and("tipo").is(TRANSFER_PENDING))),
                    new Update().set("movimientos.$.idPagoProveedor", payment.idProveedor())
                            .set("movimientos.$.estadoPago", state),
                    FindAndModifyOptions.options().returnNew(true), BilleteraUniversal.class);
            return updated != null ? updated : billeteras.findById(remitenteId)
                    .orElseThrow(WalletNotFoundException::new);
        }
        if (!"APROBADO".equals(state) && !"RECHAZADO".equals(state) && !"CANCELADO".equals(state)) {
            throw new IllegalStateException("Pagos devolviÃ³ un estado no reconocido: " + state);
        }

        if ("APROBADO".equals(state)) {
            acreditarTransferenciaRecibida(remitenteId, movement, payment);
            BilleteraUniversal updated = mongoOperations.findAndModify(
                    Query.query(Criteria.where("_id").is(remitenteId)
                            .and("movimientos").elemMatch(Criteria.where("operacionId")
                                    .is(movement.getOperacionId()).and("tipo").is(TRANSFER_PENDING))),
                    new Update().set("movimientos.$.idPagoProveedor", payment.idProveedor())
                            .set("movimientos.$.estadoPago", state)
                            .set("movimientos.$.tipo", TRANSFER_SENT),
                    FindAndModifyOptions.options().returnNew(true), BilleteraUniversal.class);
            if (updated != null) {
                return updated;
            }
            BilleteraUniversal current = billeteras.findById(remitenteId)
                    .orElseThrow(WalletNotFoundException::new);
            MovimientoBilletera latest = movimiento(current, movement.getOperacionId());
            if (latest != null && TRANSFER_SENT.equals(latest.getTipo())
                    && payment.idProveedor().equals(latest.getIdPagoProveedor())) {
                return current;
            }
            throw new IllegalStateException("No se pudo cerrar el estado de la transferencia aprobada.");
        }

        BilleteraUniversal updated = mongoOperations.findAndModify(
                Query.query(Criteria.where("_id").is(remitenteId)
                        .and("movimientos").elemMatch(Criteria.where("operacionId")
                                .is(movement.getOperacionId()).and("tipo").is(TRANSFER_PENDING))),
                new Update().inc("saldo", movement.getMonto())
                        .set("movimientos.$.idPagoProveedor", payment.idProveedor())
                        .set("movimientos.$.estadoPago", state)
                        .set("movimientos.$.tipo", TRANSFER_REJECTED),
                FindAndModifyOptions.options().returnNew(true), BilleteraUniversal.class);
        if (updated != null) {
            return updated;
        }
        BilleteraUniversal current = billeteras.findById(remitenteId)
                .orElseThrow(WalletNotFoundException::new);
        MovimientoBilletera latest = movimiento(current, movement.getOperacionId());
        if (latest != null && TRANSFER_REJECTED.equals(latest.getTipo())
                && payment.idProveedor().equals(latest.getIdPagoProveedor())) {
            return current;
        }
        throw new IllegalStateException("No se pudo devolver el saldo de la transferencia rechazada.");
    }

    private void acreditarTransferenciaRecibida(
            String remitenteId, MovimientoBilletera enviada, ResultadoPago payment) {
        String destinatarioId = enviada.getContraparteId();
        if (destinatarioId == null || destinatarioId.isBlank()) {
            throw new IllegalStateException("La transferencia no tiene un destinatario asociado.");
        }
        MovimientoBilletera recibida = new MovimientoBilletera(
                payment.idProveedor(), TRANSFER_RECEIVED,
                "Dinero recibido por transferencia DigiTrans", enviada.getMonto(), LocalDateTime.now());
        recibida.setServicio("Billetera");
        recibida.setEstadoPago("APROBADO");
        recibida.setIdPagoProveedor(payment.idProveedor());
        recibida.setContraparteId(remitenteId);

        BilleteraUniversal credited = mongoOperations.findAndModify(
                Query.query(Criteria.where("_id").is(destinatarioId)
                        .and("activadaPorUsuario").is(true)
                        .and("movimientos.operacionId").ne(payment.idProveedor())),
                new Update().inc("saldo", enviada.getMonto())
                        .push("movimientos").atPosition(0).each(recibida),
                FindAndModifyOptions.options().returnNew(true), BilleteraUniversal.class);
        if (credited != null) {
            return;
        }
        BilleteraUniversal current = billeteras.findById(destinatarioId)
                .orElseThrow(() -> new IllegalStateException("La Billetera destinataria ya no existe."));
        MovimientoBilletera existing = movimiento(current, payment.idProveedor());
        if (existing != null && TRANSFER_RECEIVED.equals(existing.getTipo())
                && existing.getMonto().compareTo(enviada.getMonto()) == 0
                && remitenteId.equals(existing.getContraparteId())) {
            return;
        }
        throw new IllegalStateException("No se pudo acreditar la Billetera destinataria.");
    }

    private static void validarTransferenciaExistente(
            MovimientoBilletera movement, BigDecimal monto, String llave, String destinatarioId) {
        if (!(TRANSFER_PENDING.equals(movement.getTipo()) || TRANSFER_SENT.equals(movement.getTipo())
                || TRANSFER_REJECTED.equals(movement.getTipo()))
                || movement.getMonto() == null || movement.getMonto().compareTo(monto) != 0
                || !llave.equals(movement.getLlaveContraparte())
                || destinatarioId == null || !destinatarioId.equals(movement.getContraparteId())) {
            throw new IllegalArgumentException("El identificador de operaciÃ³n ya se usÃ³ con otros datos.");
        }
    }

    private ResultadoPago iniciarPagoRecuperado(
            String usuarioId, MovimientoBilletera movement, String correo) {
        String pagador = correo != null && !correo.isBlank()
                ? validarCorreoPagador(correo)
                : validarCorreoPagador(movement.getCorreoPagador());
        return pagosClient.iniciar(
                referenciaPago(usuarioId, movement.getOperacionId()),
                movement.getMonto(), movement.getDescripcion(), pagador);
    }

    private BilleteraUniversal aplicarResultadoPago(
            String usuarioId, MovimientoBilletera movement, ResultadoPago payment) {
        String state = payment.estado();
        if ("PENDIENTE".equals(state)) {
            Query query = Query.query(Criteria.where("_id").is(usuarioId)
                    .and("movimientos").elemMatch(Criteria.where("operacionId")
                            .is(movement.getOperacionId()).and("tipo").is(TOP_UP_PENDING)));
            BilleteraUniversal updated = mongoOperations.findAndModify(
                    query,
                    new Update().set("movimientos.$.idPagoProveedor", payment.idProveedor())
                            .set("movimientos.$.estadoPago", state),
                    FindAndModifyOptions.options().returnNew(true),
                    BilleteraUniversal.class);
            if (updated != null) {
                return updated;
            }
            return currentAfterPaymentRace(usuarioId, movement, payment);
        }

        if (!"APROBADO".equals(state) && !"RECHAZADO".equals(state) && !"CANCELADO".equals(state)) {
            throw new IllegalStateException("Pagos devolvió un estado no reconocido: " + state);
        }

        Criteria criteria = Criteria.where("_id").is(usuarioId)
                .and("activadaPorUsuario").is(true)
                .and("movimientos").elemMatch(Criteria.where("operacionId")
                        .is(movement.getOperacionId()).and("tipo").is(TOP_UP_PENDING));
        if ("APROBADO".equals(state)) {
            criteria.and("estado").is(EstadoTarjeta.ACTIVA.name());
        }
        Update update = new Update()
                .set("movimientos.$.idPagoProveedor", payment.idProveedor())
                .set("movimientos.$.estadoPago", state)
                .set("movimientos.$.tipo", "APROBADO".equals(state) ? "ABONO" : TOP_UP_REJECTED);
        if ("APROBADO".equals(state)) {
            update.inc("saldo", movement.getMonto());
        }
        BilleteraUniversal updated = mongoOperations.findAndModify(
                Query.query(criteria), update, FindAndModifyOptions.options().returnNew(true),
                BilleteraUniversal.class);
        if (updated != null) {
            return updated;
        }
        return currentAfterPaymentRace(usuarioId, movement, payment);
    }

    private BilleteraUniversal currentAfterPaymentRace(
            String usuarioId, MovimientoBilletera original, ResultadoPago payment) {
        BilleteraUniversal current = billeteras.findById(usuarioId)
                .orElseThrow(WalletNotFoundException::new);
        MovimientoBilletera latest = movimiento(current, original.getOperacionId());
        if (latest != null && payment.idProveedor().equals(latest.getIdPagoProveedor())) {
            if (latest.getMonto().compareTo(original.getMonto()) == 0
                    && ("ABONO".equals(latest.getTipo()) && "APROBADO".equals(latest.getEstadoPago())
                            || TOP_UP_REJECTED.equals(latest.getTipo())
                                    && payment.estado().equals(latest.getEstadoPago())
                            || TOP_UP_PENDING.equals(latest.getTipo())
                                    && payment.estado().equals(latest.getEstadoPago()))) {
                return current;
            }
        }
        if ("APROBADO".equals(payment.estado())
                && current.getEstado() == EstadoTarjeta.CONGELADA) {
            throw new WalletFrozenException();
        }
        if (latest != null && !TOP_UP_PENDING.equals(latest.getTipo())) {
            throw new IllegalArgumentException(
                    "El identificador de operación ya se finalizó con otros datos.");
        }
        throw new IllegalStateException("No se pudo actualizar el estado de la carga de saldo.");
    }

    private static MovimientoBilletera movimiento(BilleteraUniversal wallet, String operacionId) {
        return wallet.getMovimientos().stream()
                .filter(item -> operacionId.equals(item.getOperacionId()))
                .findFirst()
                .orElse(null);
    }

    private static void validarCargaExistente(
            MovimientoBilletera movement, BigDecimal monto, String metodoPago) {
        if (!(TOP_UP_PENDING.equals(movement.getTipo())
                || "ABONO".equals(movement.getTipo())
                || TOP_UP_REJECTED.equals(movement.getTipo()))
                || movement.getMonto().compareTo(monto) != 0
                || !metodoPago.equals(movement.getMetodoPago())) {
            throw new IllegalArgumentException("El identificador de operación ya se usó con otros datos.");
        }
    }

    private static String validarMetodoPago(String metodoPago) {
        if ("PSE".equals(metodoPago) || "TARJETA_CREDITO_DEBITO".equals(metodoPago)) {
            return metodoPago;
        }
        throw new IllegalArgumentException("Selecciona PSE o tarjeta crédito/débito.");
    }

    private static String validarCorreoPagador(String correo) {
        if (correo == null || correo.isBlank() || correo.trim().length() > 254
                || !correo.trim().matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")) {
            throw new IllegalArgumentException("No se encontró un correo válido para iniciar el pago.");
        }
        return correo.trim();
    }

    private static void validarMontoCarga(BigDecimal monto) {
        if (monto.stripTrailingZeros().scale() > 2) {
            throw new IllegalArgumentException("El monto debe tener máximo dos decimales.");
        }
    }

    private static String descripcionCarga(String metodoPago) {
        return "Carga simulada de saldo con "
                + ("PSE".equals(metodoPago) ? "PSE" : "tarjeta crédito/débito");
    }

    private static String referenciaPago(String usuarioId, String operacionId) {
        return UUID.nameUUIDFromBytes((usuarioId + ":" + operacionId)
                .getBytes(StandardCharsets.UTF_8)).toString();
    }

    private static String referenciaTransferencia(String usuarioId, String operacionId) {
        return UUID.nameUUIDFromBytes(("TRANSFERENCIA:" + usuarioId + ":" + operacionId)
                .getBytes(StandardCharsets.UTF_8)).toString();
    }

    private static void validarMovimiento(BigDecimal monto, String operacionId) {
        if (monto == null || monto.compareTo(BigDecimal.ZERO) <= 0
                || monto.compareTo(MONTO_MAXIMO_SIMULADO) > 0) {
            throw new IllegalArgumentException("El monto debe ser mayor que cero y no superar $1.000.000 COP.");
        }
        if (monto.stripTrailingZeros().scale() > 2) {
            throw new IllegalArgumentException("El monto debe tener máximo dos decimales.");
        }
        if (operacionId == null || operacionId.isBlank() || operacionId.length() > 100) {
            throw new IllegalArgumentException("Se requiere un identificador de operación válido.");
        }
    }

    private static String validarMotivo(String motivo) {
        if (motivo == null || motivo.isBlank() || motivo.trim().length() < 5
                || motivo.trim().length() > 200) {
            throw new IllegalArgumentException("Escribe un motivo de soporte de 5 a 200 caracteres.");
        }
        return motivo.trim();
    }

    private static String validarOperacionId(String operacionId) {
        if (operacionId == null || operacionId.isBlank() || operacionId.length() > 100) {
            throw new IllegalArgumentException("Se requiere un identificador de operación válido.");
        }
        return operacionId.trim();
    }

    private static String generarNumeroTarjeta() {
        return "UNI-" + UUID.randomUUID().toString()
                .replace("-", "").substring(0, 12).toUpperCase();
    }

    public record TarjetaDesactivadaAdmin(
            String usuarioId,
            String numeroTarjeta,
            BigDecimal saldoAlDesactivar,
            DisenoTarjeta diseno,
            LocalDateTime desactivadaEn,
            boolean saldoTransferido) {
    }

    public record ArchivedCardPage(
            List<TarjetaDesactivadaAdmin> cards,
            int pageIndex,
            boolean hasPrevious,
            boolean hasNext) {
    }

    public record DashboardSummary(
            long totalCuentas, long tarjetasActivas, long tarjetasCongeladas, BigDecimal saldoAdministrado) {
    }

    public record ReservaLlaveDigitrans(String llave, LocalDateTime activaEn, boolean cambio) {
    }

    public record DestinatarioDigitrans(String usuarioId, String llave) {
    }

    public static class LlaveDigitransOcupadaException extends IllegalArgumentException {
        private final List<String> sugerencias;

        public LlaveDigitransOcupadaException(String llave, List<String> sugerencias) {
            super("La llave " + llave + " ya está ocupada. Prueba una de estas alternativas.");
            this.sugerencias = List.copyOf(sugerencias);
        }

        public List<String> getSugerencias() { return sugerencias; }
    }

    public static class CambioLlaveNoDisponibleException extends IllegalStateException {
        private final LocalDateTime disponibleEn;

        public CambioLlaveNoDisponibleException(LocalDateTime disponibleEn) {
            super("Puedes cambiar tu Llave Digitrans nuevamente después de " + disponibleEn + ".");
            this.disponibleEn = disponibleEn;
        }

        public LocalDateTime getDisponibleEn() { return disponibleEn; }
    }

    public static class DestinatarioDigitransNoEncontradoException extends IllegalArgumentException {
        public DestinatarioDigitransNoEncontradoException() {
            super("No encontramos una cuenta Digitrans activa con esa llave.");
        }
    }

    public static class WalletNotFoundException extends RuntimeException {
        public WalletNotFoundException() {
            super("No existe una tarjeta universal para la cuenta solicitada.");
        }
    }

    public static class WalletFrozenException extends RuntimeException {
        public WalletFrozenException() {
            super("La tarjeta Digitrans está congelada y no puede realizar transacciones.");
        }
    }
}
