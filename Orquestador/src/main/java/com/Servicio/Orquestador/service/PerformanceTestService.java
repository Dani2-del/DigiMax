package com.Servicio.Orquestador.service;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.io.ByteArrayOutputStream;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import jakarta.annotation.PreDestroy;

/** Runs a small allowlist of local k6 scripts; browser input never becomes a shell command. */
@Service
public class PerformanceTestService {

    private static final Pattern EMAIL = Pattern.compile("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$");
    private static final Pattern DATABASE_IN_URI = Pattern.compile("^mongodb(?:\\+srv)?://[^/]+/([^?]*)");
    private static final Pattern ANSI = Pattern.compile("\\u001B\\[[;\\d]*m");
    private static final Pattern SECRET_ASSIGNMENT = Pattern.compile(
            "(?i)([\\\"']?(?:password|passwd|secret|token|authorization|api[_-]?key|service[_-]?key|encryption[_-]?key|private[_-]?key|client[_-]?secret)[\\\"']?\\s*[:=]\\s*[\\\"']?)([^\\\"',\\s}]+)");
    private static final Pattern BEARER_TOKEN = Pattern.compile("(?i)(Bearer\\s+)[A-Za-z0-9._~+/-]+=*");
    private static final int LOG_TAIL_BYTES = 64 * 1024;
    private static final int MAX_RUN_LOG_BYTES = 8 * 1024 * 1024;
    private static final long RUN_LOG_DRAIN_MILLIS = 10_000;
    private static final long PROCESS_TIMEOUT_MINUTES = 12;

    public record Dependency(String name, boolean available, String detail) { }
    public record Readiness(boolean enabled, boolean loginReady, boolean registrationReady, boolean transportReady,
            boolean paymentsReady, boolean correoReady, boolean walletReady, boolean mobileRechargeReady,
            boolean lectorReady, boolean securityReady, boolean communicationsReady,
            String databaseName, List<Dependency> dependencies, RunStatus latestRun) { }
    public record RunRequest(String scenario, int vus, int iterations, String email, String password,
            boolean confirmHighVolume, boolean confirmTestDatabase, boolean confirmTransportTestAccount,
            int rechargePassages, boolean confirmWalletTestAccount, boolean confirmMobileTestAccount,
            boolean confirmLectorTestData) { }
    public record RunStatus(String id, String scenario, int vus, int iterations, String state,
            Instant startedAt, Instant finishedAt, long durationMs, String output) { }

    private final boolean enabled;
    private final JwtRuntimeEnvironment jwtRuntime;
    private final String k6Executable;
    private final String accessUrl;
    private final String transportUrl;
    private final String transportAccessUrl;
    private final String paymentsUrl;
    private final String walletUrl;
    private final String mobileUrl;
    private final String lectorUrl;
    private final String securityUrl;
    private final String communicationsUrl;
    private final String transportMongoUri;
    private final String paymentsMongoUri;
    private final String walletMongoUri;
    private final String mobileMongoUri;
    private final String lectorMongoUri;
    private final String communicationsMongoUri;
    private final String correoUrl;
    private final String mailpitUrl;
    private final String accessMongoUri;
    private final String accessDatabase;
    private final Path mailpitExecutable;
    private final int maxVus;
    private final int maxIterations;
    private final Path projectRoot;
    private final Path logsDirectory;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "orquestador-performance-test");
        thread.setDaemon(true);
        return thread;
    });

    private volatile RunState latestRun;
    private volatile Process mailpitProcess;
    private volatile Process correoProcess;
    private volatile Process accessProcess;
    private volatile Process transportProcess;
    private volatile Process paymentsProcess;
    private volatile Process walletProcess;
    private volatile Process mobileProcess;
    private volatile Process lectorProcess;
    private volatile Process securityProcess;
    private volatile Process communicationsProcess;

    public PerformanceTestService(
            JwtRuntimeEnvironment jwtRuntime,
            @Value("${orquestador.pruebas.enabled:false}") boolean enabled,
            @Value("${orquestador.pruebas.k6:k6}") String k6Executable,
            @Value("${orquestador.pruebas.access-url:http://127.0.0.1:8180}") String accessUrl,
            @Value("${orquestador.pruebas.transport-url:http://127.0.0.1:8181}") String transportUrl,
            @Value("${orquestador.pruebas.payments-url:http://127.0.0.1:8185}") String paymentsUrl,
            @Value("${orquestador.pruebas.wallet-url:http://127.0.0.1:8199}") String walletUrl,
            @Value("${orquestador.pruebas.mobile-url:http://127.0.0.1:8183}") String mobileUrl,
            @Value("${orquestador.pruebas.lector-url:http://127.0.0.1:8186}") String lectorUrl,
            @Value("${orquestador.pruebas.security-url:http://127.0.0.1:8188}") String securityUrl,
            @Value("${orquestador.pruebas.communications-url:http://127.0.0.1:8189}") String communicationsUrl,
            @Value("${orquestador.pruebas.correo-url:http://127.0.0.1:8084}") String correoUrl,
            @Value("${orquestador.pruebas.mailpit-url:http://127.0.0.1:8025}") String mailpitUrl,
            @Value("${orquestador.pruebas.access-mongodb-uri:${ACCESO_MONGODB_URI:mongodb://localhost:27017/digitrans_acceso}}") String mongoUri,
            @Value("${orquestador.pruebas.mailpit-executable:}") String mailpitExecutable,
            @Value("${orquestador.pruebas.max-vus:100}") int maxVus,
            @Value("${orquestador.pruebas.max-iterations:100}") int maxIterations,
            @Value("${orquestador.raiz:..}") String rootProperty) throws IOException {
        this.jwtRuntime = jwtRuntime;
        this.enabled = enabled;
        this.k6Executable = k6Executable;
        this.accessUrl = requireLoopback(accessUrl, "Acceso");
        this.transportUrl = requireLoopback(transportUrl, "Transporte");
        this.transportAccessUrl = this.accessUrl;
        this.lectorUrl = requireLoopback(lectorUrl, "Lector");
        this.securityUrl = requireLoopback(securityUrl, "Seguridad");
        this.communicationsUrl = requireLoopback(communicationsUrl, "Comunicaciones");
        this.paymentsUrl = requireLoopback(paymentsUrl, "Pagos");
        this.walletUrl = requireLoopback(walletUrl, "Billetera");
        this.mobileUrl = requireLoopback(mobileUrl, "Recargas Móviles");
        this.transportMongoUri = databaseUri(System.getenv("TRANSPORTE_MONGODB_URI"), "digitrans_transporte_loadtest");
        this.paymentsMongoUri = databaseUri(System.getenv("PAGOS_MONGODB_URI"), "digitrans_pagos_loadtest");
        this.walletMongoUri = databaseUri(System.getenv("BILLETERA_MONGODB_URI"), "digitrans_billetera_loadtest");
        this.mobileMongoUri = databaseUri(System.getenv("RECARGAS_MONGODB_URI"), "digitrans_recargas_loadtest");
        this.lectorMongoUri = databaseUri(System.getenv("LECTOR_MONGODB_URI"), "digitrans_lector_loadtest");
        this.communicationsMongoUri = databaseUri(System.getenv("COMUNICACIONES_MONGODB_URI"), "digitrans_comunicaciones_loadtest");
        this.correoUrl = requireLoopback(correoUrl, "Correo");
        this.mailpitUrl = requireLoopback(mailpitUrl, "Mailpit");
        this.accessMongoUri = mongoUri;
        this.accessDatabase = databaseName(mongoUri);
        this.projectRoot = resolveProjectRoot(rootProperty);
        this.mailpitExecutable = resolveMailpitExecutable(mailpitExecutable, this.projectRoot);
        this.maxVus = Math.max(1, Math.min(100, maxVus));
        this.maxIterations = Math.max(1, Math.min(100, maxIterations));
        this.logsDirectory = projectRoot.resolve("Orquestador").resolve("logs").resolve("performance");
        Files.createDirectories(logsDirectory);
    }

    public Readiness readiness() {
        List<Dependency> dependencies = new ArrayList<>();
        boolean k6Ready = checkK6();
        boolean jwtKeysReady = jwtRuntime.keysReady();
        boolean redisReady = redisAvailable();
        boolean accessResponds = checkHttp(accessUrl + "/login", 200);
        boolean accessOwned = accessProcess != null && accessProcess.isAlive() && accessResponds;
        boolean accessCanStart = !accessResponds && !isPortOpen(portOf(accessUrl))
                && accessDatabaseIsSafe() && hasProcessEnvironment("APP_JWT_SECRET") && jwtKeysReady && redisReady
                && hasProcessEnvironment("ACCOUNT_SECURITY_API_KEY");
        boolean correoRunning = checkHttp(correoUrl + "/api/internal/test-mode", 200);
        boolean correoCanStart = !correoRunning && !isPortOpen(portOf(correoUrl))
                && hasProcessEnvironment("MAIL_SERVICE_API_KEY");
        boolean mailpitRunning = checkHttp(mailpitUrl + "/api/v1/messages?limit=1", 200);
        boolean mailpitCanStart = !mailpitRunning && !isPortOpen(portOf(mailpitUrl))
                && mailpitExecutable != null && Files.isRegularFile(mailpitExecutable);
        boolean databaseSafe = isTestDatabase(accessDatabase);
        boolean transportAccessResponds = accessOwned || accessCanStart;
        boolean transportDatabaseSafe = isTestDatabase(databaseName(transportMongoUri));
        boolean paymentsDatabaseSafe = isTestDatabase(databaseName(paymentsMongoUri));
        boolean walletDatabaseSafe = "digitrans_billetera_loadtest".equals(databaseName(walletMongoUri));
        boolean transportResponds = checkHttp(transportUrl + "/login", 302);
        boolean transportCanStart = !transportResponds && !isPortOpen(portOf(transportUrl))
                && transportDatabaseSafe && accessDatabaseIsSafe() && jwtKeysReady && redisReady
                && hasProcessEnvironment("MAIL_SERVICE_API_KEY");
        boolean paymentsResponds = checkHttp(paymentsUrl + "/", 404);
        boolean transportOwned = transportProcess != null && transportProcess.isAlive() && transportResponds;
        boolean paymentsOwned = paymentsProcess != null && paymentsProcess.isAlive() && paymentsResponds;
        boolean walletResponds = checkHttp(walletUrl + "/api/wallet/me", 302);
        boolean walletOwned = walletProcess != null && walletProcess.isAlive() && walletResponds;
        boolean walletCanStart = !walletResponds && !isPortOpen(portOf(walletUrl))
                && walletDatabaseSafe && accessDatabaseIsSafe() && jwtKeysReady && redisReady;
        boolean mobileDatabaseSafe = "digitrans_recargas_loadtest".equals(databaseName(mobileMongoUri));
        boolean mobileResponds = checkHttp(mobileUrl + "/", 302);
        boolean mobileOwned = mobileProcess != null && mobileProcess.isAlive() && mobileResponds;
        boolean mobileCanStart = !mobileResponds && !isPortOpen(portOf(mobileUrl))
                && mobileDatabaseSafe && accessDatabaseIsSafe() && jwtKeysReady && redisReady
                && hasProcessEnvironment("PAGOS_SERVICE_API_KEY");
        boolean lectorDatabaseSafe = "digitrans_lector_loadtest".equals(databaseName(lectorMongoUri));
        // This endpoint is protected by Lector's admin filter. An unauthenticated
        // request must receive 401; that is the expected liveness response here.
        boolean lectorResponds = checkHttp(lectorUrl + "/api/rfid/tarjetas", 401);
        boolean lectorOwned = lectorProcess != null && lectorProcess.isAlive() && lectorResponds;
        boolean lectorApiKeyReady = hasProcessEnvironment("LECTOR_API_KEY");
        boolean lectorPortAvailable = lectorOwned || !isPortOpen(portOf(lectorUrl));
        boolean lectorCanStart = !lectorResponds && !isPortOpen(portOf(lectorUrl))
                && lectorDatabaseSafe && walletDatabaseSafe && accessDatabaseIsSafe()
                && jwtKeysReady && redisReady && lectorApiKeyReady;
        boolean securityResponds = checkHttp(securityUrl + "/", 302);
        boolean securityOwned = securityProcess != null && securityProcess.isAlive() && securityResponds;
        boolean securityPortAvailable = securityOwned || !isPortOpen(portOf(securityUrl));
        boolean securityApiKeyReady = hasProcessEnvironment("ACCOUNT_SECURITY_API_KEY");
        boolean securityMailKeyReady = hasProcessEnvironment("MAIL_SERVICE_API_KEY");
        boolean securityCanStart = !securityResponds && securityPortAvailable
                && accessDatabaseIsSafe() && jwtKeysReady && redisReady
                && securityApiKeyReady && securityMailKeyReady;
        boolean communicationsDatabaseSafe = "digitrans_comunicaciones_loadtest".equals(databaseName(communicationsMongoUri));
        boolean communicationsResponds = checkHttp(communicationsUrl + "/", 302);
        boolean communicationsOwned = communicationsProcess != null && communicationsProcess.isAlive() && communicationsResponds;
        boolean communicationsPortAvailable = communicationsOwned || !isPortOpen(portOf(communicationsUrl));
        boolean communicationsCanStart = !communicationsResponds && communicationsPortAvailable
                && communicationsDatabaseSafe && accessDatabaseIsSafe() && jwtKeysReady && redisReady;
        boolean paymentsCanStart = !paymentsResponds && !isPortOpen(portOf(paymentsUrl))
                && paymentsDatabaseSafe && hasProcessEnvironment("PAGOS_SERVICE_API_KEY");
        boolean paymentsReady = enabled && k6Ready && paymentsDatabaseSafe
                && hasProcessEnvironment("PAGOS_SERVICE_API_KEY") && (paymentsOwned || paymentsCanStart);
        boolean correoReady = enabled && k6Ready && hasProcessEnvironment("MAIL_SERVICE_API_KEY")
                && (correoRunning || correoCanStart)
                && (mailpitRunning || mailpitCanStart);
        boolean walletReady = enabled && k6Ready && redisReady && jwtKeysReady && walletDatabaseSafe && accessDatabaseIsSafe()
                && correoReady && (accessOwned || accessCanStart) && (walletOwned || walletCanStart);
        boolean mobileRechargeReady = enabled && k6Ready && redisReady && jwtKeysReady && mobileDatabaseSafe
                && paymentsDatabaseSafe && accessDatabaseIsSafe() && hasProcessEnvironment("PAGOS_SERVICE_API_KEY")
                && (accessOwned || accessCanStart) && (paymentsOwned || paymentsCanStart)
                && (walletOwned || walletCanStart) && (mobileOwned || mobileCanStart);
        boolean lectorReady = enabled && k6Ready && redisReady && jwtKeysReady && lectorDatabaseSafe
                && walletDatabaseSafe && accessDatabaseIsSafe() && hasProcessEnvironment("LECTOR_API_KEY")
                && (accessOwned || accessCanStart) && (walletOwned || walletCanStart)
                && (lectorOwned || lectorCanStart);
        boolean securityReady = enabled && k6Ready && redisReady && jwtKeysReady && accessDatabaseIsSafe()
                && securityApiKeyReady && securityMailKeyReady
                && (accessOwned || accessCanStart) && (securityOwned || securityCanStart);
        boolean communicationsReady = enabled && k6Ready && redisReady && jwtKeysReady
                && communicationsDatabaseSafe && accessDatabaseIsSafe()
                && (accessOwned || accessCanStart) && (communicationsOwned || communicationsCanStart);
        String paymentsDetail = paymentsOwned ? "Servicio de pagos simulado iniciado por Orquestador"
                : paymentsResponds ? "Puerto 8185 ocupado por una instancia no controlada"
                : paymentsMongoUri == null ? "No se recibió PAGOS_MONGODB_URI al iniciar Orquestador"
                : !paymentsDatabaseSafe ? "La URI de Pagos no apunta a una base aislada de carga"
                : !hasProcessEnvironment("PAGOS_SERVICE_API_KEY") ? "No se recibió PAGOS_SERVICE_API_KEY al iniciar Orquestador"
                : paymentsCanStart ? "Se iniciará aislado con proveedor simulado en el puerto 8185"
                : "No se pudo validar el puerto local de Pagos";

        dependencies.add(new Dependency("Pruebas habilitadas", enabled,
                enabled ? "Activadas por configuracion local" : "Activa ORQUESTADOR_TESTS_ENABLED=true para habilitarlas"));
        dependencies.add(new Dependency("k6", k6Ready,
                k6Ready ? "Ejecutable disponible" : "No se encontro k6; revisa PATH o K6_EXECUTABLE"));
        dependencies.add(new Dependency("Redis de sesiones", redisReady,
                redisReady ? "Disponible en " + redisUrlForDisplay()
                        : "No responde Redis; inicia Redis antes de preparar módulos con sesión"));
        dependencies.add(new Dependency("Acceso", accessOwned || accessCanStart,
                accessOwned ? "Instancia aislada iniciada y controlada por Orquestador"
                        : accessResponds ? "Puerto de pruebas ocupado por instancia no controlada; se bloqueara por seguridad"
                                : accessCanStart ? "Se iniciara en el puerto local 8180 al ejecutar"
                                : "Falta URI aislada, claves RSA, Redis o ACCOUNT_SECURITY_API_KEY en el entorno de Orquestador"));
        dependencies.add(new Dependency("Correo", correoRunning || correoCanStart,
                correoRunning ? "Perfil loadtest confirmado; enlazado a Mailpit local"
                        : correoCanStart ? "Se iniciara con el perfil loadtest al ejecutar"
                                : "Falta MAIL_SERVICE_API_KEY para iniciar Correo de pruebas"));
        dependencies.add(new Dependency("Mailpit", mailpitRunning || mailpitCanStart,
                mailpitRunning ? "SMTP/API locales disponibles"
                        : mailpitCanStart ? "Se iniciara localmente al ejecutar"
                                : "No se encontro mailpit.exe en la carpeta local del proyecto"));
        dependencies.add(new Dependency("Base de datos de pruebas", databaseSafe,
                databaseSafe ? "Nombre detectado: " + accessDatabase : "URI no indica una base con nombre test, prueba o loadtest"));
        dependencies.add(new Dependency("Acceso para Transporte", transportAccessResponds,
                transportAccessResponds ? "Acceso aislado disponible o se iniciará en el puerto local 8180"
                        : "Falta preparar la base aislada de Acceso para Transporte"));
        dependencies.add(new Dependency("Pagos de pruebas", paymentsOwned || paymentsCanStart, paymentsDetail));
        dependencies.add(new Dependency("Billetera de pruebas", walletOwned || walletCanStart,
                walletOwned ? "Instancia aislada iniciada por Orquestador"
                        : walletResponds ? "Puerto de Billetera ocupado por una instancia no controlada"
                        : walletMongoUri == null ? "No se recibió BILLETERA_MONGODB_URI al iniciar Orquestador"
                        : !walletDatabaseSafe ? "La URI debe apuntar exactamente a digitrans_billetera_loadtest"
                        : walletCanStart ? "Se iniciará aislada en el puerto local 8199"
                        : "No se pudo validar el puerto local de Billetera"));
        dependencies.add(new Dependency("Correo de pruebas", correoRunning || correoCanStart,
                correoRunning ? "Perfil loadtest confirmado; solo entrega local"
                        : correoCanStart ? "Se iniciara con el perfil loadtest al ejecutar"
                                : "Falta MAIL_SERVICE_API_KEY para iniciar Correo de pruebas"));
        dependencies.add(new Dependency("Transporte", transportOwned || transportCanStart,
                transportOwned ? "Instancia aislada iniciada por Orquestador"
                        : transportResponds ? "Puerto de Transporte ocupado por una instancia no controlada"
                        : transportCanStart ? "Se iniciará aislado en el puerto local 8181"
                                : "Falta URI de Transporte o una dependencia de pruebas"));
        dependencies.add(new Dependency("Pagos para Recargas Móviles", paymentsOwned || paymentsCanStart,
                paymentsDetail));
        dependencies.add(new Dependency("Billetera para Recargas Móviles", walletOwned || walletCanStart,
                walletOwned ? "Instancia aislada disponible en el puerto local 8199"
                        : walletCanStart ? "Se iniciará aislada en el puerto local 8199"
                                : "Falta la base aislada de Billetera o una dependencia local"));
        dependencies.add(new Dependency("Base de datos de Recargas Móviles", mobileDatabaseSafe,
                mobileDatabaseSafe ? "Nombre detectado: " + databaseName(mobileMongoUri)
                        : mobileMongoUri == null ? "No se recibió RECARGAS_MONGODB_URI al iniciar Orquestador"
                                : "La URI debe apuntar exactamente a digitrans_recargas_loadtest"));
        dependencies.add(new Dependency("Recargas Móviles", mobileOwned || mobileCanStart,
                mobileOwned ? "Instancia aislada iniciada por Orquestador"
                        : mobileResponds ? "Puerto de Recargas Móviles ocupado por una instancia no controlada"
                        : mobileCanStart ? "Se iniciará aislado en el puerto local 8183"
                                : "Falta una URI aislada, Redis, claves JWT o la clave de Pagos"));

        dependencies.add(new Dependency("Billetera para Lector", walletOwned || walletCanStart,
                walletOwned ? "Instancia aislada disponible en el puerto local 8199"
                        : walletCanStart ? "Se iniciará aislada en el puerto local 8199"
                                : "Falta la base aislada de Billetera o una dependencia local"));
        dependencies.add(new Dependency("Base de datos de Lector", lectorDatabaseSafe,
                lectorDatabaseSafe ? "Nombre detectado: " + databaseName(lectorMongoUri)
                        : lectorMongoUri == null ? "No se recibió LECTOR_MONGODB_URI al iniciar Orquestador"
                                : "La URI debe apuntar exactamente a digitrans_lector_loadtest"));
        dependencies.add(new Dependency("Clave API de Lector", lectorApiKeyReady,
                lectorApiKeyReady ? "Disponible para iniciar Lector aislado"
                        : "No se recibió LECTOR_API_KEY al iniciar Orquestador; reinicia con scripts\\Iniciar-Orquestador.ps1"));
        dependencies.add(new Dependency("Puerto local de Lector", lectorPortAvailable,
                lectorOwned ? "Lector aislado controlado por Orquestador"
                        : lectorPortAvailable ? "Puerto 8186 disponible"
                                : "El puerto 8186 está ocupado por un proceso ajeno al laboratorio"));
        dependencies.add(new Dependency("Lector", lectorOwned || lectorCanStart,
                lectorOwned ? "Instancia aislada iniciada por Orquestador"
                        : lectorResponds ? "Puerto de Lector ocupado por una instancia no controlada"
                        : lectorCanStart ? "Se iniciará aislado en el puerto local 8186"
                        : !lectorDatabaseSafe ? "Falta la base aislada digitrans_lector_loadtest"
                        : !walletDatabaseSafe ? "Falta la base aislada digitrans_billetera_loadtest"
                        : !accessDatabaseIsSafe() ? "Acceso no apunta a una base aislada de pruebas"
                        : !lectorApiKeyReady ? "Falta LECTOR_API_KEY en el entorno de Orquestador"
                        : !lectorPortAvailable ? "El puerto local 8186 está ocupado"
                        : !jwtKeysReady ? "Faltan las claves JWT en el entorno de Orquestador"
                        : !redisReady ? "Redis no está disponible"
                        : "No se pudo validar el inicio local de Lector"));

        dependencies.add(new Dependency("Clave API de Seguridad", securityApiKeyReady,
                securityApiKeyReady ? "Disponible para iniciar Seguridad aislado"
                        : "No se recibio ACCOUNT_SECURITY_API_KEY al iniciar Orquestador"));
        dependencies.add(new Dependency("Clave API de Correo para Seguridad", securityMailKeyReady,
                securityMailKeyReady ? "Disponible para iniciar Seguridad aislado"
                        : "No se recibio MAIL_SERVICE_API_KEY al iniciar Orquestador"));
        dependencies.add(new Dependency("Puerto local de Seguridad", securityPortAvailable,
                securityOwned ? "Seguridad de pruebas controlado por Orquestador"
                        : securityPortAvailable ? "Puerto 8188 disponible"
                                : "El puerto 8188 esta ocupado por una instancia ajena al laboratorio"));
        dependencies.add(new Dependency("Seguridad", securityOwned || securityCanStart,
                securityOwned ? "Instancia aislada iniciada y controlada por Orquestador"
                        : securityResponds ? "Puerto 8188 ocupado por una instancia no controlada"
                        : securityCanStart ? "Se iniciara aislado en el puerto local 8188 y consultara Acceso loadtest"
                        : !accessDatabaseIsSafe() ? "Acceso no apunta a una base aislada de pruebas"
                        : !securityApiKeyReady ? "Falta ACCOUNT_SECURITY_API_KEY en el entorno de Orquestador"
                        : !securityMailKeyReady ? "Falta MAIL_SERVICE_API_KEY en el entorno de Orquestador"
                        : !jwtKeysReady ? "Faltan las claves JWT en el entorno de Orquestador"
                        : !redisReady ? "Redis no esta disponible"
                        : "No se pudo validar el inicio local de Seguridad"));
        dependencies.add(new Dependency("Base de datos de Comunicaciones", communicationsDatabaseSafe,
                communicationsDatabaseSafe ? "Nombre detectado: " + databaseName(communicationsMongoUri)
                        : communicationsMongoUri == null ? "No se recibió COMUNICACIONES_MONGODB_URI al iniciar Orquestador"
                                : "La URI debe apuntar exactamente a digitrans_comunicaciones_loadtest"));
        dependencies.add(new Dependency("Puerto local de Comunicaciones", communicationsPortAvailable,
                communicationsOwned ? "Comunicaciones de pruebas controlado por Orquestador"
                        : communicationsPortAvailable ? "Puerto 8189 disponible"
                                : "El puerto 8189 está ocupado por una instancia ajena al laboratorio"));
        dependencies.add(new Dependency("Comunicaciones", communicationsOwned || communicationsCanStart,
                communicationsOwned ? "Instancia aislada iniciada y controlada por Orquestador"
                        : communicationsResponds ? "Puerto 8189 ocupado por una instancia no controlada"
                        : communicationsCanStart ? "Se iniciará aislado en el puerto local 8189"
                        : !communicationsDatabaseSafe ? "Falta la base aislada digitrans_comunicaciones_loadtest"
                        : !accessDatabaseIsSafe() ? "Acceso no apunta a una base aislada de pruebas"
                        : !jwtKeysReady ? "Faltan las claves JWT en el entorno de Orquestador"
                        : !redisReady ? "Redis no está disponible"
                        : "No se pudo validar el inicio local de Comunicaciones"));

        boolean loginReady = enabled && k6Ready && redisReady && jwtKeysReady && databaseSafe && accessDatabaseIsSafe()
                && (accessOwned || accessCanStart);
        boolean registrationReady = loginReady && (correoRunning || correoCanStart)
                && (mailpitRunning || mailpitCanStart);
        boolean transportReady = enabled && k6Ready && redisReady && jwtKeysReady && databaseSafe && accessDatabaseIsSafe()
                && transportDatabaseSafe && paymentsDatabaseSafe && transportAccessResponds
                && (transportOwned || transportCanStart) && (paymentsOwned || paymentsCanStart);

        return new Readiness(enabled, loginReady, registrationReady, transportReady, paymentsReady, correoReady,
                walletReady, mobileRechargeReady, lectorReady, securityReady, communicationsReady,
                accessDatabase, List.copyOf(dependencies), status());
    }

    public synchronized RunStatus start(RunRequest request) {
        if (!enabled) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Las pruebas están deshabilitadas. Configura ORQUESTADOR_TESTS_ENABLED=true.");
        }
        if (request == null || request.scenario() == null
                || !(request.scenario().equals("login") || request.scenario().equals("registration")
                        || List.of("transport", "transport-ride", "transport-recharge", "payments", "correo",
                                "wallet-browse", "mobile-recharge", "lector-browse", "lector-read",
                                "security-dashboard", "communications-inbox").contains(request.scenario()))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Escenario de prueba desconocido.");
        }
        if (request.vus() < 1 || request.vus() > maxVus || request.iterations() < request.vus()
                || request.iterations() > maxIterations || request.iterations() % request.vus() != 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Usa de 1 a " + maxVus + " VUs e iteraciones divisibles entre VUs, hasta " + maxIterations + ".");
        }
        if ((request.vus() > 5 || request.iterations() > 5) && !request.confirmHighVolume()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Confirma que autorizas una prueba de carga mayor a cinco operaciones.");
        }
        boolean needsPassword = !List.of("payments", "correo").contains(request.scenario());
        if (needsPassword && (request.password() == null || request.password().length() < 8 || request.password().length() > 200)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La contraseña de prueba debe tener entre 8 y 200 caracteres.");
        }
        boolean usesAccountPool = request.scenario().startsWith("transport") || request.scenario().startsWith("wallet-")
                || request.scenario().equals("mobile-recharge");
        List<String> emailPool = usesAccountPool
                ? parseTransportEmails(request.email()) : List.of();
        if (usesAccountPool && emailPool.size() < request.vus()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Indica un correo distinto por cada usuario virtual.");
        }
        if (request.scenario().equals("login")
                && (request.email() == null || !EMAIL.matcher(request.email().trim()).matches())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Indica un correo válido de una cuenta de prueba.");
        }
        if (request.scenario().startsWith("lector-")
                && (request.email() == null || !EMAIL.matcher(request.email().trim()).matches())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Indica la cuenta de prueba autorizada para administrar Lector.");
        }
        if ("security-dashboard".equals(request.scenario())
                && (request.email() == null || !EMAIL.matcher(request.email().trim()).matches())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Indica el correo de una cuenta de Acceso aislada para la prueba de Seguridad.");
        }
        if ("communications-inbox".equals(request.scenario())
                && (request.email() == null || !EMAIL.matcher(request.email().trim()).matches())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Indica el correo de una cuenta de Acceso aislada para la prueba de Comunicaciones.");
        }
        if (request.scenario().equals("transport-recharge")
                && (request.rechargePassages() < 1 || request.rechargePassages() > 1_000_000)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Usa una cantidad positiva de pasajes o un monto de hasta $1.000.000 COP.");
        }
        if (request.scenario().equals("payments")
                && (request.rechargePassages() < 1 || request.rechargePassages() > 1_000_000)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Usa un monto positivo de hasta $1.000.000 COP.");
        }

        Readiness ready = readiness();
        if (request.scenario().equals("login") && !ready.loginReady()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "No se puede preparar Acceso/k6; revisa las dependencias y la base de pruebas.");
        }
        if (request.scenario().equals("registration")
                && (!ready.registrationReady() || !request.confirmTestDatabase())) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "No se puede preparar Correo/Mailpit o falta confirmar la base aislada de pruebas.");
        }
        if (request.scenario().startsWith("transport")
                && (!ready.transportReady() || !request.confirmTransportTestAccount())) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Inicia Acceso y Transporte, e indica que usaras una cuenta dedicada de pruebas.");
        }
        if (request.scenario().startsWith("wallet-")
                && (!ready.walletReady() || !request.confirmWalletTestAccount())) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Billetera requiere Acceso y Billetera en bases aisladas, y confirmar las cuentas de prueba.");
        }
        if (request.scenario().equals("mobile-recharge")
                && (!ready.mobileRechargeReady() || !request.confirmMobileTestAccount())) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Recargas Móviles requiere Acceso, Pagos, Billetera y Recargas Móviles aislados; confirma las cuentas de prueba.");
        }
        if (request.scenario().startsWith("lector-") && !ready.lectorReady()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Lector requiere Acceso, Billetera, Redis y Lector en bases aisladas; revisa las dependencias del laboratorio.");
        }
        if ("security-dashboard".equals(request.scenario()) && !ready.securityReady()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Seguridad requiere Acceso loadtest, Redis, claves JWT y claves de servicio; revisa las dependencias.");
        }
        if ("communications-inbox".equals(request.scenario()) && !ready.communicationsReady()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Comunicaciones requiere Acceso loadtest, Redis, claves JWT y la base digitrans_comunicaciones_loadtest.");
        }
        if ("lector-read".equals(request.scenario()) && !request.confirmLectorTestData()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Confirma que autorizas débitos de prueba en las billeteras aisladas.");
        }
        if (request.scenario().equals("payments") && !ready.paymentsReady()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "No se puede preparar Pagos simulado; revisa la URI aislada y PAGOS_SERVICE_API_KEY.");
        }
        if (request.scenario().equals("payments") && !request.confirmTestDatabase()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Confirma que Pagos escribira operaciones en su base aislada de pruebas.");
        }
        if (request.scenario().equals("correo") && !ready.correoReady()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "No se puede preparar Correo/Mailpit; revisa sus dependencias locales.");
        }
        if (latestRun != null && List.of("PREPARING", "RUNNING", "CAPTURING_LOGS", "QUEUED").contains(latestRun.state)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Ya hay una prueba en ejecución.");
        }

        String id = UUID.randomUUID().toString();
        Path script = projectRoot.resolve("scripts").resolve("performance")
                .resolve(switch (request.scenario()) {
                    case "login" -> "login.js";
                    case "registration" -> "registration.js";
                    case "transport" -> "transport-browse.js";
                    case "transport-ride" -> "transport-ride.js";
                    case "payments" -> "payments.js";
                    case "correo" -> "correo.js";
                    case "wallet-browse" -> "wallet-browse.js";
                    case "mobile-recharge" -> "mobile-recharge.js";
                    case "lector-browse" -> "lector-browse.js";
                    case "lector-read" -> "lector-read.js";
                    case "security-dashboard" -> "security-dashboard.js";
                    case "communications-inbox" -> "communications-inbox.js";
                    default -> "transport-recharge.js";
                });
        if (!Files.isRegularFile(script)) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "No se encontró el script k6 permitido.");
        }
        RunState run = new RunState(id, request.scenario(), request.vus(), request.iterations(),
                request.rechargePassages(), script,
                logsDirectory.resolve(id + ".log"));
        latestRun = run;
        executor.submit(() -> execute(run, request.email(), emailPool, request.password()));
        return run.toDto();
    }

    public RunStatus status() {
        RunState run = latestRun;
        return run == null ? new RunStatus("", "", 0, 0, "IDLE", null, null, 0, "") : run.toDto();
    }

    public synchronized void prepareTransportEnvironment() {
        prepareEnvironment("transport");
    }

    public synchronized void prepareEnvironment(String module) {
        if (!enabled) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Las pruebas están deshabilitadas. Configura ORQUESTADOR_TESTS_ENABLED=true.");
        }
        if (latestRun != null && List.of("PREPARING", "RUNNING", "CAPTURING_LOGS", "QUEUED").contains(latestRun.state)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Espera a que termine la prueba activa antes de preparar el entorno.");
        }
        Readiness ready = readiness();
        if ("transport".equals(module) && !ready.transportReady()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "No se puede preparar Transporte. Revisa las dependencias indicadas en el laboratorio.");
        }
        if ("payments".equals(module) && !ready.paymentsReady()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "No se puede preparar Pagos simulado. Revisa las dependencias indicadas en el laboratorio.");
        }
        if ("correo".equals(module) && !ready.correoReady()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "No se puede preparar Correo/Mailpit. Revisa las dependencias indicadas en el laboratorio.");
        }
        if ("wallet".equals(module) && !ready.walletReady()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "No se puede preparar Billetera. Revisa Acceso, Correo/Mailpit y las bases aisladas en el laboratorio.");
        }
        if ("mobile".equals(module) && !ready.mobileRechargeReady()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "No se puede preparar Recargas Móviles. Revisa las dependencias y bases aisladas indicadas en el laboratorio.");
        }
        if ("lector".equals(module) && !ready.lectorReady()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "No se puede preparar Lector. Revisa Acceso, Billetera, Redis y sus bases aisladas.");
        }
        if ("security".equals(module) && !ready.securityReady()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "No se puede preparar Seguridad. Revisa Acceso loadtest, Redis y las claves de servicio.");
        }
        if ("communications".equals(module) && !ready.communicationsReady()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "No se puede preparar Comunicaciones. Revisa Acceso loadtest, Redis, JWT y la base aislada.");
        }
        if ("access".equals(module) && !ready.loginReady()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "No se puede preparar Acceso. Revisa Acceso, k6 y la base aislada en el laboratorio.");
        }
        if (!List.of("access", "transport", "payments", "correo", "wallet", "mobile", "lector", "security", "communications").contains(module)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Módulo de pruebas desconocido.");
        }
        try {
            if ("access".equals(module)) {
                ensureAccess();
                if (ready.registrationReady()) {
                    ensureMailpit();
                    ensureTestCorreo();
                }
            } else if ("payments".equals(module)) {
                ensureTestPayments();
            } else if ("correo".equals(module)) {
                ensureMailpit();
                ensureTestCorreo();
            } else if ("transport".equals(module)) {
                ensureMailpit();
                ensureTestCorreo();
                ensureAccess();
                ensureTestPayments();
                ensureTestTransport();
            } else if ("wallet".equals(module)) {
                ensureMailpit();
                ensureTestCorreo();
                ensureAccess();
                ensureTestWallet();
            } else if ("mobile".equals(module)) {
                ensureAccess();
                ensureTestPayments();
                ensureTestWallet();
                ensureTestMobileRecharge();
            } else if ("lector".equals(module)) {
                ensureAccess();
                ensureTestWallet();
                ensureTestLector();
            } else if ("security".equals(module)) {
                ensureAccess();
                ensureTestSecurity();
            } else if ("communications".equals(module)) {
                ensureAccess();
                ensureTestCommunications();
            }
        } catch (IOException | InterruptedException exception) {
            if (exception instanceof InterruptedException) Thread.currentThread().interrupt();
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "No se pudo preparar el entorno aislado. Revisa Orquestador/logs/performance.");
        } catch (RuntimeException exception) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    exception.getMessage() == null ? "No se pudo preparar el entorno aislado." : exception.getMessage());
        }
    }

    public String startupLog(String component) {
        String fileName = logFileName(component);
        return redactSecrets(tail(logsDirectory.resolve(fileName)));
    }

    public String dependencyLogs(List<String> components) {
        if (components == null || components.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Selecciona al menos un servicio.");
        }
        StringBuilder output = new StringBuilder();
        for (String component : new LinkedHashSet<>(components)) {
            String normalized = component == null ? "" : component.trim().toLowerCase(Locale.ROOT);
            if (normalized.isEmpty()) continue;
            if (!output.isEmpty()) output.append("\n\n");
            output.append("========== ").append(normalized).append(" ==========\n")
                    .append(startupLog(normalized));
        }
        return output.toString();
    }

    public String executionDependencyLogs(String runId, List<String> components) {
        if (components == null || components.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Selecciona al menos un servicio.");
        }
        try {
            if (!UUID.fromString(runId).toString().equalsIgnoreCase(runId)) {
                throw new IllegalArgumentException("Invalid run id");
            }
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "ID de ejecución no válido.");
        }

        Path runDirectory = logsDirectory.resolve("runs").resolve(runId).normalize();
        Path runsDirectory = logsDirectory.resolve("runs").normalize();
        RunState current = latestRun != null && latestRun.id.equals(runId) ? latestRun : null;
        if (!runDirectory.startsWith(runsDirectory) || (current == null && !Files.isDirectory(runDirectory))) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No hay logs guardados para esa ejecución.");
        }

        StringBuilder output = new StringBuilder();
        for (String value : new LinkedHashSet<>(components)) {
            String component = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
            if (component.isEmpty()) continue;
            String fileName = logFileName(component);
            if (!output.isEmpty()) output.append("\n\n");
            output.append("========== ").append(component).append(" · ejecución ")
                    .append(runId).append(" ==========\n");

            Path archivedLog = runDirectory.resolve(component + ".log");
            String content = "";
            try {
                if (Files.isRegularFile(archivedLog)) {
                    content = Files.readString(archivedLog, StandardCharsets.UTF_8);
                } else if (current != null && current.dependencyLogOffsets != null) {
                    long offset = current.dependencyLogOffsets.getOrDefault(component, 0L);
                    content = readLogFromOffset(logsDirectory.resolve(fileName), offset);
                } else if (current != null) {
                    content = startupLog(component);
                }
            } catch (IOException exception) {
                content = "No se pudo leer el log guardado para este servicio.";
            }
            output.append(redactSecrets(content));
        }
        return output.toString();
    }

    private void execute(RunState run, String email, List<String> emailPool, String password) {
        run.startedAt = Instant.now();
        run.state = "PREPARING";
        try {
            if ("payments".equals(run.scenario)) {
                ensureTestPayments();
            } else if ("correo".equals(run.scenario)) {
                ensureMailpit();
                ensureTestCorreo();
            } else if ("registration".equals(run.scenario)) {
                ensureAccess();
                ensureMailpit();
                ensureTestCorreo();
            } else if (run.scenario.startsWith("transport")) {
                ensureAccess();
                ensureMailpit();
                ensureTestCorreo();
                ensureTestPayments();
                ensureTestTransport();
            } else if (run.scenario.startsWith("wallet-")) {
                ensureAccess();
                ensureTestWallet();
            } else if ("mobile-recharge".equals(run.scenario)) {
                ensureAccess();
                ensureTestPayments();
                ensureTestWallet();
                ensureTestMobileRecharge();
            } else if (run.scenario.startsWith("lector-")) {
                ensureAccess();
                ensureTestWallet();
                ensureTestLector();
            } else if ("security-dashboard".equals(run.scenario)) {
                ensureAccess();
                ensureTestSecurity();
            } else if ("communications-inbox".equals(run.scenario)) {
                ensureAccess();
                ensureTestCommunications();
            } else {
                ensureAccess();
            }
            run.dependencyLogOffsets = captureDependencyLogOffsets(run.scenario);
            run.state = "RUNNING";
            List<String> command = List.of(k6Executable, "run", run.script.toString());
            ProcessBuilder builder = new ProcessBuilder(command)
                    .directory(projectRoot.toFile())
                    .redirectErrorStream(true)
                    .redirectOutput(run.logFile.toFile());
            configureChildEnvironment(builder, run, email, emailPool, password);
            run.process = builder.start();
            boolean finished = run.process.waitFor(PROCESS_TIMEOUT_MINUTES, TimeUnit.MINUTES);
            if (!finished) {
                run.state = "TIMED_OUT";
                stopProcessTree(run.process);
            } else {
                run.exitCode = run.process.exitValue();
                run.state = run.exitCode == 0 ? "SUCCEEDED" : "FAILED";
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            run.state = "CANCELLED";
            stopProcessTree(run.process);
        } catch (IOException exception) {
            run.state = "FAILED";
            run.failure = safeFailure(exception);
        } catch (RuntimeException exception) {
            run.state = "FAILED";
            run.failure = exception.getMessage() == null
                    ? exception.getClass().getSimpleName() : exception.getMessage();
        } finally {
            run.finishedAt = Instant.now();
            if (run.dependencyLogOffsets != null) {
                String terminalState = run.state;
                run.state = "CAPTURING_LOGS";
                if (!"CANCELLED".equals(terminalState)) drainServiceLogs();
                persistExecutionLogs(run);
                run.state = terminalState;
            }
            run.process = null;
        }
    }

    private Map<String, Long> captureDependencyLogOffsets(String scenario) {
        Map<String, Long> offsets = new LinkedHashMap<>();
        for (String component : executionLogComponents(scenario)) {
            Path file = logsDirectory.resolve(logFileName(component));
            try {
                offsets.put(component, Files.isRegularFile(file) ? Files.size(file) : 0L);
            } catch (IOException exception) {
                offsets.put(component, 0L);
            }
        }
        return Map.copyOf(offsets);
    }

    private static List<String> executionLogComponents(String scenario) {
        if ("registration".equals(scenario)) return List.of("access", "correo", "mail");
        if (scenario.startsWith("transport")) return List.of("transport", "access", "correo", "mail", "payments");
        if (scenario.startsWith("wallet-")) return List.of("wallet", "access");
        if ("mobile-recharge".equals(scenario)) return List.of("mobile", "payments", "wallet", "access");
        if (scenario.startsWith("lector-")) return List.of("lector", "wallet", "access");
        if ("security-dashboard".equals(scenario)) return List.of("security", "access");
        if ("communications-inbox".equals(scenario)) return List.of("communications", "access");
        if ("payments".equals(scenario)) return List.of("payments");
        if ("correo".equals(scenario)) return List.of("correo", "mail");
        return List.of("access");
    }

    private void persistExecutionLogs(RunState run) {
        Path runDirectory = logsDirectory.resolve("runs").resolve(run.id);
        try {
            Files.createDirectories(runDirectory);
        } catch (IOException exception) {
            return;
        }
        run.dependencyLogOffsets.forEach((component, offset) -> {
            Path source = logsDirectory.resolve(logFileName(component));
            Path destination = runDirectory.resolve(component + ".log");
            Path temporary = runDirectory.resolve(component + ".log.tmp");
            try {
                Files.writeString(temporary, readLogFromOffset(source, offset), StandardCharsets.UTF_8);
                try {
                    Files.move(temporary, destination, StandardCopyOption.REPLACE_EXISTING,
                            StandardCopyOption.ATOMIC_MOVE);
                } catch (IOException atomicMoveUnsupported) {
                    Files.move(temporary, destination, StandardCopyOption.REPLACE_EXISTING);
                }
            } catch (IOException exception) {
                try {
                    Files.writeString(temporary, "No se pudo guardar el log de este servicio.\n",
                            StandardCharsets.UTF_8);
                    Files.move(temporary, destination, StandardCopyOption.REPLACE_EXISTING);
                } catch (IOException ignored) {
                    // Keep the k6 result even if a service log cannot be archived.
                }
            }
        });
    }

    private static void drainServiceLogs() {
        try {
            Thread.sleep(RUN_LOG_DRAIN_MILLIS);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
    }

    private static String logFileName(String component) {
        return switch (component == null ? "" : component) {
            case "access" -> "acceso-test.log";
            case "mail" -> "mailpit.log";
            case "correo" -> "correo-loadtest.log";
            case "payments" -> "pagos-loadtest.log";
            case "wallet" -> "billetera-loadtest.log";
            case "mobile" -> "recargas-moviles-loadtest.log";
            case "lector" -> "lector-loadtest.log";
            case "security" -> "seguridad-loadtest.log";
            case "communications" -> "comunicaciones-loadtest.log";
            case "transport" -> "transporte-loadtest.log";
            default -> throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Log de pruebas desconocido.");
        };
    }

    private synchronized void ensureAccess() throws IOException, InterruptedException {
        if (accessProcess != null && accessProcess.isAlive()) {
            awaitHttp(accessUrl + "/login", 200, 90, accessProcess, "Acceso de pruebas");
            return;
        }
        if (!accessDatabaseIsSafe() || !hasProcessEnvironment("APP_JWT_SECRET")
                || !jwtRuntime.keysReady()
                || !redisAvailable()
                || !hasProcessEnvironment("ACCOUNT_SECURITY_API_KEY")) {
            throw new IllegalStateException("Falta URI aislada, claves RSA, Redis o ACCOUNT_SECURITY_API_KEY.");
        }
        if (checkHttp(accessUrl + "/login", 200)) {
            throw new IllegalStateException("El puerto de Acceso de pruebas ya lo usa una instancia que Orquestador no inició; se detuvo por seguridad.");
        }

        ProcessBuilder builder = gradleBootRun(projectRoot.resolve("Acceso"), "acceso-test.log", null);
        Map<String, String> environment = builder.environment();
        addGradleEnvironment(environment);
        environment.remove("SPRING_PROFILES_ACTIVE");
        environment.put("SERVER_PORT", portOf(accessUrl));
        environment.put("PAGOS_BIND_ADDRESS", "127.0.0.1");
        environment.put("ACCESO_MONGODB_URI", accessMongoUri);
        copyEnvironment("APP_JWT_PRIVATE_KEY", environment);
        copyEnvironment("APP_JWT_PUBLIC_KEY", environment);
        copyEnvironment("REDIS_URL", environment);
        environment.put("MAIL_SERVICE_URL", correoUrl);
        environment.put("APP_JWT_SECRET", System.getenv("APP_JWT_SECRET"));
        copyEnvironment("ACCOUNT_SECURITY_API_KEY", environment);
        environment.put("APP_OAUTH_GOOGLE_ENABLED", "false");
        environment.put("APP_PUBLIC_URL", accessUrl);
        copyEnvironment("MAIL_SERVICE_API_KEY", environment);
        copyEnvironment("MFA_ENCRYPTION_KEY", environment);
        accessProcess = builder.start();
        awaitHttp(accessUrl + "/login", 200, 120, accessProcess, "Acceso de pruebas");
    }

    private synchronized void ensureMailpit() throws IOException, InterruptedException {
        if (checkHttp(mailpitUrl + "/api/v1/messages?limit=1", 200)) return;
        if (mailpitExecutable == null || !Files.isRegularFile(mailpitExecutable)) {
            throw new IllegalStateException("No se encontró mailpit.exe en la carpeta local del proyecto.");
        }
        if (isPortOpen(portOf(mailpitUrl))) {
            throw new IllegalStateException("El puerto de Mailpit está ocupado por un servicio que no responde como Mailpit.");
        }
        ProcessBuilder builder = new ProcessBuilder(mailpitExecutable.toString(),
                "--listen", hostAndPort(mailpitUrl), "--smtp", "127.0.0.1:1025")
                .directory(projectRoot.toFile())
                .redirectErrorStream(true)
                .redirectOutput(logsDirectory.resolve("mailpit.log").toFile());
        setMinimalWindowsEnvironment(builder.environment());
        mailpitProcess = builder.start();
        awaitHttp(mailpitUrl + "/api/v1/messages?limit=1", 200, 20, mailpitProcess, "Mailpit");
    }

    private synchronized void ensureTestCorreo() throws IOException, InterruptedException {
        if (checkHttp(correoUrl + "/api/internal/test-mode", 200)) return;
        if (!hasProcessEnvironment("MAIL_SERVICE_API_KEY")) {
            throw new IllegalStateException("Falta MAIL_SERVICE_API_KEY para iniciar Correo en modo de pruebas.");
        }
        if (isPortOpen(portOf(correoUrl))) {
            throw new IllegalStateException("El puerto de Correo está ocupado por otra instancia. Orquestador no la detuvo; cierra la instancia normal y reintenta.");
        }
        ProcessBuilder builder = gradleBootRun(projectRoot.resolve("Correo"), "correo-loadtest.log",
                "--args=--spring.profiles.active=loadtest");
        Map<String, String> environment = builder.environment();
        addGradleEnvironment(environment);
        removeSmtpOverrides(environment);
        environment.put("SERVER_PORT", portOf(correoUrl));
        environment.put("MAIL_SERVICE_API_KEY", System.getenv("MAIL_SERVICE_API_KEY"));
        correoProcess = builder.start();
        awaitHttp(correoUrl + "/api/internal/test-mode", 200, 120, correoProcess, "Correo con perfil loadtest");
    }

    private synchronized void ensureTestPayments() throws IOException, InterruptedException {
        if (paymentsProcess != null && paymentsProcess.isAlive()
                && checkHttp(paymentsUrl + "/", 404)) return;
        if (!isTestDatabase(databaseName(paymentsMongoUri)) || paymentsMongoUri == null
                || !hasProcessEnvironment("PAGOS_SERVICE_API_KEY")) {
            throw new IllegalStateException("Pagos de pruebas requiere URI aislada y PAGOS_SERVICE_API_KEY.");
        }
        if (isPortOpen(portOf(paymentsUrl))) {
            throw new IllegalStateException("El puerto de Pagos de pruebas ya está ocupado; no se modificó esa instancia.");
        }
        ProcessBuilder builder = gradleBootRun(projectRoot.resolve("Pagos"), "pagos-loadtest.log", null);
        Map<String, String> environment = builder.environment();
        addGradleEnvironment(environment);
        environment.put("SERVER_PORT", portOf(paymentsUrl));
        environment.put("SERVER_ADDRESS", "127.0.0.1");
        environment.put("PAGOS_MONGODB_URI", paymentsMongoUri);
        environment.put("PAGOS_PROVIDER", "simulado");
        environment.put("PAGOS_SIMULATED_APPROVAL_DELAY_SECONDS", "0");
        copyEnvironment("PAGOS_SERVICE_API_KEY", environment);
        paymentsProcess = builder.start();
        awaitHttp(paymentsUrl + "/", 404, 120, paymentsProcess, "Pagos simulado");
    }

    private synchronized void ensureTestWallet() throws IOException, InterruptedException {
        if (walletProcess != null && walletProcess.isAlive()
                && checkHttp(walletUrl + "/api/wallet/me", 302)) return;
        if (!"digitrans_billetera_loadtest".equals(databaseName(walletMongoUri))
                || walletMongoUri == null || !accessDatabaseIsSafe()) {
            throw new IllegalStateException("Billetera de pruebas requiere BILLETERA_MONGODB_URI y Acceso aislado.");
        }
        if (isPortOpen(portOf(walletUrl))) {
            throw new IllegalStateException("El puerto de Billetera de pruebas ya está ocupado; no se modificó esa instancia.");
        }
        ProcessBuilder builder = gradleBootRun(projectRoot.resolve("Billetera"), "billetera-loadtest.log", null);
        Map<String, String> environment = builder.environment();
        addGradleEnvironment(environment);
        environment.put("SERVER_PORT", portOf(walletUrl));
        environment.put("SERVER_ADDRESS", "127.0.0.1");
        environment.put("BILLETERA_MONGODB_URI", walletMongoUri);
        environment.put("ACCESO_BASE_URL", accessUrl);
        copyEnvironment("APP_JWT_PUBLIC_KEY", environment);
        copyEnvironment("REDIS_URL", environment);
        environment.put("PAGOS_BASE_URL", paymentsUrl);
        environment.put("MAIL_SERVICE_URL", correoUrl);
        environment.put("APP_COOKIE_SECURE", "false");
        copyEnvironment("PAGOS_SERVICE_API_KEY", environment);
        copyEnvironment("MAIL_SERVICE_API_KEY", environment);
        copyEnvironment("LECTOR_API_KEY", environment);
        walletProcess = builder.start();
        awaitHttp(walletUrl + "/api/wallet/me", 302, 120, walletProcess, "Billetera aislada");
    }

    private synchronized void ensureTestTransport() throws IOException, InterruptedException {
        if (transportProcess != null && transportProcess.isAlive()
                && checkHttp(transportUrl + "/login", 302)) return;
        if (!isTestDatabase(databaseName(transportMongoUri)) || transportMongoUri == null
                || !accessDatabaseIsSafe() || !hasProcessEnvironment("MAIL_SERVICE_API_KEY")) {
            throw new IllegalStateException("Transporte de pruebas requiere bases aisladas de Acceso y Transporte.");
        }
        if (isPortOpen(portOf(transportUrl))) {
            throw new IllegalStateException("El puerto de Transporte de pruebas ya está ocupado; no se modificó esa instancia.");
        }
        ProcessBuilder builder = gradleBootRun(projectRoot.resolve("Transporte"), "transporte-loadtest.log", null);
        Map<String, String> environment = builder.environment();
        addGradleEnvironment(environment);
        environment.put("SERVER_PORT", portOf(transportUrl));
        environment.put("TRANSPORTE_MONGODB_URI", transportMongoUri);
        environment.put("ACCESO_BASE_URL", accessUrl);
        copyEnvironment("APP_JWT_PUBLIC_KEY", environment);
        copyEnvironment("REDIS_URL", environment);
        environment.put("PAGOS_BASE_URL", paymentsUrl);
        environment.put("BILLETERA_BASE_URL", "http://127.0.0.1:8099");
        environment.put("MAIL_SERVICE_URL", correoUrl);
        copyEnvironment("MAIL_SERVICE_API_KEY", environment);
        copyEnvironment("PAGOS_SERVICE_API_KEY", environment);
        transportProcess = builder.start();
        awaitHttp(transportUrl + "/login", 302, 120, transportProcess, "Transporte aislado");
    }

    private synchronized void ensureTestMobileRecharge() throws IOException, InterruptedException {
        if (mobileProcess != null && mobileProcess.isAlive() && checkHttp(mobileUrl + "/", 302)) return;
        if (!"digitrans_recargas_loadtest".equals(databaseName(mobileMongoUri)) || mobileMongoUri == null
                || !accessDatabaseIsSafe() || !hasProcessEnvironment("PAGOS_SERVICE_API_KEY")) {
            throw new IllegalStateException("Recargas Móviles requiere RECARGAS_MONGODB_URI aislada y Pagos simulado.");
        }
        if (isPortOpen(portOf(mobileUrl))) {
            throw new IllegalStateException("El puerto de Recargas Móviles de pruebas ya está ocupado; no se modificó esa instancia.");
        }
        ProcessBuilder builder = gradleBootRun(projectRoot.resolve("RecargasMovil"), "recargas-moviles-loadtest.log", null);
        Map<String, String> environment = builder.environment();
        addGradleEnvironment(environment);
        environment.put("SERVER_PORT", portOf(mobileUrl));
        environment.put("SERVER_ADDRESS", "127.0.0.1");
        environment.put("RECARGAS_MONGODB_URI", mobileMongoUri);
        environment.put("ACCESO_BASE_URL", accessUrl);
        environment.put("BILLETERA_BASE_URL", walletUrl);
        environment.put("PAGOS_BASE_URL", paymentsUrl);
        environment.put("APP_COOKIE_SECURE", "false");
        copyEnvironment("APP_JWT_PUBLIC_KEY", environment);
        copyEnvironment("REDIS_URL", environment);
        copyEnvironment("PAGOS_SERVICE_API_KEY", environment);
        mobileProcess = builder.start();
        awaitHttp(mobileUrl + "/", 302, 120, mobileProcess, "Recargas Móviles aislado");
    }

    private synchronized void ensureTestLector() throws IOException, InterruptedException {
        if (lectorProcess != null && lectorProcess.isAlive()
                && checkHttp(lectorUrl + "/api/rfid/tarjetas", 401)) return;
        if (!"digitrans_lector_loadtest".equals(databaseName(lectorMongoUri)) || lectorMongoUri == null
                || !"digitrans_billetera_loadtest".equals(databaseName(walletMongoUri))
                || !accessDatabaseIsSafe() || !hasProcessEnvironment("LECTOR_API_KEY")) {
            throw new IllegalStateException("Lector requiere LECTOR_MONGODB_URI y BILLETERA_MONGODB_URI aisladas, Acceso y LECTOR_API_KEY.");
        }
        if (isPortOpen(portOf(lectorUrl))) {
            throw new IllegalStateException("El puerto de Lector de pruebas ya estÃ¡ ocupado; no se modificÃ³ esa instancia.");
        }
        ProcessBuilder builder = gradleBootRun(projectRoot.resolve("Lector"), "lector-loadtest.log", null);
        Map<String, String> environment = builder.environment();
        addGradleEnvironment(environment);
        environment.put("SERVER_PORT", portOf(lectorUrl));
        environment.put("LECTOR_BIND_ADDRESS", "127.0.0.1");
        environment.put("LECTOR_MONGODB_URI", lectorMongoUri);
        environment.put("ACCESO_BASE_URL", accessUrl);
        environment.put("BILLETERA_BASE_URL", walletUrl);
        copyEnvironment("APP_JWT_PUBLIC_KEY", environment);
        copyEnvironment("REDIS_URL", environment);
        copyEnvironment("LECTOR_API_KEY", environment);
        lectorProcess = builder.start();
        awaitHttp(lectorUrl + "/api/rfid/tarjetas", 401, 120, lectorProcess, "Lector aislado");
    }

    private synchronized void ensureTestSecurity() throws IOException, InterruptedException {
        if (securityProcess != null && securityProcess.isAlive()
                && checkHttp(securityUrl + "/", 302)) return;
        if (!accessDatabaseIsSafe() || !jwtRuntime.keysReady()
                || !hasProcessEnvironment("ACCOUNT_SECURITY_API_KEY")
                || !hasProcessEnvironment("MAIL_SERVICE_API_KEY") || !redisAvailable()) {
            throw new IllegalStateException("Seguridad requiere Acceso loadtest, Redis, claves JWT y claves API de Cuenta y Correo.");
        }
        if (isPortOpen(portOf(securityUrl))) {
            throw new IllegalStateException("El puerto de Seguridad de pruebas ya estÃ¡ ocupado; no se modificÃ³ esa instancia.");
        }
        ProcessBuilder builder = gradleBootRun(
                projectRoot.resolve("Seguridad").resolve("seguridad"), "seguridad-loadtest.log", null);
        Map<String, String> environment = builder.environment();
        addGradleEnvironment(environment);
        environment.put("SERVER_PORT", portOf(securityUrl));
        environment.put("SERVER_ADDRESS", "127.0.0.1");
        environment.put("ACCESO_BASE_URL", accessUrl);
        environment.put("ACCESO_INTERNAL_URL", accessUrl);
        environment.put("APP_COOKIE_SECURE", "false");
        copyEnvironment("APP_JWT_PUBLIC_KEY", environment);
        copyEnvironment("REDIS_URL", environment);
        copyEnvironment("ACCOUNT_SECURITY_API_KEY", environment);
        copyEnvironment("MAIL_SERVICE_API_KEY", environment);
        securityProcess = builder.start();
        awaitHttp(securityUrl + "/", 302, 120, securityProcess, "Seguridad aislado");
    }

    private synchronized void ensureTestCommunications() throws IOException, InterruptedException {
        if (communicationsProcess != null && communicationsProcess.isAlive()
                && checkHttp(communicationsUrl + "/", 302)) return;
        if (!"digitrans_comunicaciones_loadtest".equals(databaseName(communicationsMongoUri))
                || !accessDatabaseIsSafe() || !jwtRuntime.keysReady() || !redisAvailable()) {
            throw new IllegalStateException("Comunicaciones requiere su base digitrans_comunicaciones_loadtest, Acceso aislado, Redis y APP_JWT_PUBLIC_KEY.");
        }
        if (isPortOpen(portOf(communicationsUrl))) {
            throw new IllegalStateException("El puerto de Comunicaciones de pruebas ya está ocupado; no se modificó esa instancia.");
        }
        ProcessBuilder builder = gradleBootRun(projectRoot.resolve("Comunicaciones"), "comunicaciones-loadtest.log", null);
        Map<String, String> environment = builder.environment();
        addGradleEnvironment(environment);
        environment.put("SERVER_PORT", portOf(communicationsUrl));
        environment.put("SERVER_ADDRESS", "127.0.0.1");
        environment.put("COMUNICACIONES_MONGODB_URI", communicationsMongoUri);
        environment.put("ACCESO_BASE_URL", accessUrl);
        environment.put("APP_COOKIE_SECURE", "false");
        copyEnvironment("APP_JWT_PUBLIC_KEY", environment);
        copyEnvironment("REDIS_URL", environment);
        communicationsProcess = builder.start();
        awaitHttp(communicationsUrl + "/", 302, 120, communicationsProcess, "Comunicaciones aislado");
    }

    private ProcessBuilder gradleBootRun(Path directory, String logName, String profileArgument) {
        List<String> command = new ArrayList<>(List.of("cmd.exe", "/c", "gradlew.bat", "--no-daemon", "bootRun"));
        if (profileArgument != null) command.add(profileArgument);
        ProcessBuilder builder = new ProcessBuilder(command).directory(directory.toFile()).redirectErrorStream(true)
                .redirectOutput(logsDirectory.resolve(logName).toFile());
        jwtRuntime.applyTo(builder.environment());
        String toolOptions = builder.environment().getOrDefault("JAVA_TOOL_OPTIONS", "").trim();
        if (!toolOptions.contains("-Dfile.encoding=UTF-8")) {
            builder.environment().put("JAVA_TOOL_OPTIONS", (toolOptions + " -Dfile.encoding=UTF-8").trim());
        }
        return builder;
    }

    private void awaitHttp(String endpoint, int expectedStatus, int timeoutSeconds, Process process, String component)
            throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds);
        while (System.nanoTime() < deadline) {
            if (process != null && !process.isAlive()) {
                throw new IllegalStateException(component + " se cerró durante el arranque. Revisa Orquestador/logs/performance.");
            }
            if (checkHttp(endpoint, expectedStatus)) return;
            Thread.sleep(500);
        }
        throw new IllegalStateException(component + " no respondió a tiempo. Revisa Orquestador/logs/performance.");
    }

    private boolean accessDatabaseIsSafe() {
        return isTestDatabase(accessDatabase) && accessMongoUri != null
                && accessMongoUri.startsWith("mongodb") && accessMongoUri.contains("/");
    }

    private static boolean hasProcessEnvironment(String name) {
        String value = System.getenv(name);
        return value != null && !value.isBlank();
    }

    private static void addGradleEnvironment(Map<String, String> environment) {
        setMinimalWindowsEnvironment(environment);
        for (String key : List.of("JAVA_HOME", "GRADLE_USER_HOME", "APPDATA", "LOCALAPPDATA", "HOMEDRIVE", "HOMEPATH")) {
            copyEnvironment(key, environment);
        }
    }

    private static void setMinimalWindowsEnvironment(Map<String, String> environment) {
        String[] keys = {"PATH", "SystemRoot", "WINDIR", "SystemDrive", "ComSpec", "TEMP", "TMP", "USERPROFILE", "JAVA_TOOL_OPTIONS"};
        Map<String, String> current = new java.util.HashMap<>(environment);
        environment.clear();
        for (String key : keys) {
            String value = current.get(key);
            if (value != null && !value.isBlank()) environment.put(key, value);
        }
    }

    private static void copyEnvironment(String key, Map<String, String> target) {
        if ("APP_JWT_PRIVATE_KEY".equals(key) || "APP_JWT_PUBLIC_KEY".equals(key)) return;
        String value = System.getenv(key);
        if (value != null && !value.isBlank()) target.put(key, value);
    }

    private static void removeSmtpOverrides(Map<String, String> environment) {
        for (String key : List.of("SMTP_HOST", "SMTP_PORT", "SMTP_USERNAME", "SMTP_PASSWORD", "SMTP_FROM",
                "SPRING_MAIL_HOST", "SPRING_MAIL_PORT", "SPRING_MAIL_USERNAME", "SPRING_MAIL_PASSWORD",
                "SPRING_MAIL_PROPERTIES_MAIL_SMTP_AUTH", "SPRING_MAIL_PROPERTIES_MAIL_SMTP_STARTTLS_ENABLE")) {
            environment.remove(key);
        }
    }

    private static boolean isPortOpen(String port) {
        try (java.net.Socket socket = new java.net.Socket()) {
            socket.connect(new java.net.InetSocketAddress("127.0.0.1", Integer.parseInt(port)), 300);
            return true;
        } catch (IOException | NumberFormatException exception) {
            return false;
        }
    }

    private static boolean redisAvailable() {
        try {
            URI uri = redisUri();
            if (!"redis".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null) return false;
            int port = uri.getPort() > 0 ? uri.getPort() : 6379;
            try (java.net.Socket socket = new java.net.Socket()) {
                socket.connect(new java.net.InetSocketAddress(uri.getHost(), port), 400);
                socket.setSoTimeout(400);
                OutputStream output = socket.getOutputStream();
                output.write("*1\r\n$4\r\nPING\r\n".getBytes(StandardCharsets.US_ASCII));
                output.flush();
                return "+PONG".equals(new BufferedReader(
                        new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII)).readLine());
            }
        } catch (IOException | IllegalArgumentException exception) {
            return false;
        }
    }

    private static URI redisUri() {
        String configured = System.getenv("REDIS_URL");
        return URI.create(configured == null || configured.isBlank()
                ? "redis://127.0.0.1:6379" : configured.trim());
    }

    private static String redisUrlForDisplay() {
        URI uri = redisUri();
        return uri.getHost() + ":" + (uri.getPort() > 0 ? uri.getPort() : 6379);
    }

    private static String portOf(String baseUrl) {
        URI uri = URI.create(baseUrl);
        int port = uri.getPort();
        return Integer.toString(port > 0 ? port : 80);
    }

    private static String hostAndPort(String baseUrl) {
        URI uri = URI.create(baseUrl);
        return uri.getHost() + ":" + portOf(baseUrl);
    }

    private static String safeFailure(IOException exception) {
        return exception.getClass().getSimpleName();
    }

    private void configureChildEnvironment(ProcessBuilder builder, RunState run, String email,
            List<String> emailPool, String password) {
        Map<String, String> environment = builder.environment();
        String path = environment.get("PATH");
        String systemRoot = environment.get("SystemRoot");
        String windir = environment.get("WINDIR");
        String temp = environment.get("TEMP");
        String tmp = environment.get("TMP");
        String userProfile = environment.get("USERPROFILE");
        environment.clear();
        put(environment, "PATH", path);
        put(environment, "SystemRoot", systemRoot);
        put(environment, "WINDIR", windir);
        put(environment, "TEMP", temp);
        put(environment, "TMP", tmp);
        put(environment, "USERPROFILE", userProfile);
        if (run.scenario.startsWith("transport")) environment.put("BASE_URL", transportAccessUrl);
        else if (run.scenario.startsWith("wallet-")) environment.put("BASE_URL", accessUrl);
        else if ("mobile-recharge".equals(run.scenario)) environment.put("BASE_URL", accessUrl);
        else if (run.scenario.startsWith("lector-")) environment.put("LECTOR_URL", lectorUrl);
        else if ("security-dashboard".equals(run.scenario)) environment.put("SECURITY_URL", securityUrl);
        else if ("communications-inbox".equals(run.scenario)) environment.put("COMMUNICATIONS_URL", communicationsUrl);
        else if ("login".equals(run.scenario) || "registration".equals(run.scenario)) environment.put("BASE_URL", accessUrl);
        environment.put("VUS", Integer.toString(run.vus));
        environment.put("ITERATIONS", Integer.toString(run.iterations));
        if (run.vus > 5 || run.iterations > 5) environment.put("ALLOW_HIGH_VOLUME", "true");
        if ("login".equals(run.scenario)) {
            environment.put("LOGIN_EMAIL", email);
            environment.put("LOGIN_PASSWORD", password);
        } else if (run.scenario.startsWith("transport")) {
            environment.put("LOGIN_EMAILS", String.join(";", emailPool));
            environment.put("LOGIN_PASSWORD", password);
            environment.put("TRANSPORT_URL", transportUrl);
            if ("transport-recharge".equals(run.scenario)) {
                environment.put("RECHARGE_PASSES", Integer.toString(run.rechargePassages));
            }
        } else if (run.scenario.startsWith("wallet-")) {
            environment.put("LOGIN_EMAILS", String.join(";", emailPool));
            environment.put("LOGIN_PASSWORD", password);
            environment.put("WALLET_URL", walletUrl);
        } else if ("mobile-recharge".equals(run.scenario)) {
            environment.put("LOGIN_EMAILS", String.join(";", emailPool));
            environment.put("LOGIN_PASSWORD", password);
            environment.put("MOBILE_URL", mobileUrl);
        } else if (run.scenario.startsWith("lector-")) {
            environment.put("LECTOR_URL", lectorUrl);
            environment.put("BASE_URL", accessUrl);
            environment.put("LOGIN_EMAIL", email);
            environment.put("LOGIN_PASSWORD", password);
        } else if ("security-dashboard".equals(run.scenario)) {
            environment.put("SECURITY_URL", securityUrl);
            environment.put("BASE_URL", accessUrl);
            environment.put("LOGIN_EMAIL", email);
            environment.put("LOGIN_PASSWORD", password);
        } else if ("communications-inbox".equals(run.scenario)) {
            environment.put("COMMUNICATIONS_URL", communicationsUrl);
            environment.put("BASE_URL", accessUrl);
            environment.put("LOGIN_EMAIL", email);
            environment.put("LOGIN_PASSWORD", password);
        } else if ("registration".equals(run.scenario)) {
            environment.put("MAILPIT_URL", mailpitUrl);
            environment.put("REGISTRATION_PASSWORD", password);
            environment.put("REGISTRATION_EMAIL_DOMAIN", "example.test");
            environment.put("ALLOW_REGISTRATION_TEST_DATA", "true");
            environment.put("MAIL_WAIT_MS", "30000");
        } else if ("payments".equals(run.scenario)) {
            environment.put("PAYMENTS_URL", paymentsUrl);
            environment.put("PAGOS_SERVICE_API_KEY", System.getenv("PAGOS_SERVICE_API_KEY"));
            environment.put("PAYMENT_AMOUNT", Integer.toString(run.rechargePassages));
        } else if ("correo".equals(run.scenario)) {
            environment.put("CORREO_URL", correoUrl);
            environment.put("MAILPIT_URL", mailpitUrl);
            environment.put("MAIL_SERVICE_API_KEY", System.getenv("MAIL_SERVICE_API_KEY"));
        }
    }

    private static void put(Map<String, String> environment, String key, String value) {
        if (value != null && !value.isBlank()) environment.put(key, value);
    }

    private static List<String> parseTransportEmails(String input) {
        if (input == null || input.isBlank()) return List.of();
        String[] values = input.trim().split("[,;\\r\\n]+");
        LinkedHashSet<String> unique = new LinkedHashSet<>();
        for (String value : values) {
            String email = value.trim().toLowerCase(Locale.ROOT);
            if (!EMAIL.matcher(email).matches()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "La lista de cuentas incluye un correo no valido.");
            }
            unique.add(email);
        }
        return List.copyOf(unique);
    }

    private boolean checkK6() {
        Process process = null;
        try {
            ProcessBuilder builder = new ProcessBuilder(k6Executable, "version").redirectErrorStream(true);
            Map<String, String> environment = builder.environment();
            String path = environment.get("PATH");
            String systemRoot = environment.get("SystemRoot");
            environment.clear();
            put(environment, "PATH", path);
            put(environment, "SystemRoot", systemRoot);
            process = builder.start();
            return process.waitFor(5, TimeUnit.SECONDS) && process.exitValue() == 0;
        } catch (IOException exception) {
            return false;
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return false;
        } finally {
            if (process != null && process.isAlive()) stopProcessTree(process);
        }
    }

    private static boolean checkHttp(String endpoint, int expectedStatus) {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) URI.create(endpoint).toURL().openConnection();
            connection.setRequestMethod("GET");
            connection.setConnectTimeout(700);
            connection.setReadTimeout(1000);
            connection.setInstanceFollowRedirects(false);
            return connection.getResponseCode() == expectedStatus;
        } catch (IOException | IllegalArgumentException exception) {
            return false;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private static String requireLoopback(String value, String service) {
        try {
            URI uri = URI.create(value);
            String host = uri.getHost();
            if (!"http".equalsIgnoreCase(uri.getScheme()) || host == null
                    || !(host.equalsIgnoreCase("localhost") || host.equals("127.0.0.1"))) {
                throw new IllegalArgumentException(service + " test URL must use localhost.");
            }
            return value.replaceAll("/+$", "");
        } catch (RuntimeException exception) {
            throw new IllegalArgumentException("Invalid local URL for " + service + ".", exception);
        }
    }

    private static String databaseName(String uri) {
        if (uri == null) return "unknown";
        Matcher matcher = DATABASE_IN_URI.matcher(uri.trim());
        if (!matcher.find() || matcher.group(1).isBlank()) return "digitrans_acceso";
        return matcher.group(1);
    }

    private static String databaseUri(String source, String databaseName) {
        if (source == null || source.isBlank()) return null;
        Matcher matcher = Pattern.compile("^(mongodb(?:\\+srv)?://[^/]+/)[^?]*(\\?.*)?$").matcher(source.trim());
        if (!matcher.matches()) return null;
        return matcher.group(1) + databaseName + (matcher.group(2) == null ? "" : matcher.group(2));
    }

    private static boolean isTestDatabase(String name) {
        String normalized = name == null ? "" : name.toLowerCase(Locale.ROOT);
        return normalized.contains("test") || normalized.contains("prueba") || normalized.contains("loadtest");
    }

    private static Path resolveProjectRoot(String rootProperty) {
        Path configured = Path.of(rootProperty).toAbsolutePath().normalize();
        if (Files.isDirectory(configured.resolve("scripts").resolve("performance"))) return configured;
        Path current = Path.of("").toAbsolutePath().normalize();
        if (Files.isDirectory(current.resolve("scripts").resolve("performance"))) return current;
        Path parent = current.getParent();
        if (parent != null && Files.isDirectory(parent.resolve("scripts").resolve("performance"))) return parent;
        throw new IllegalStateException("No se encontró la raíz del proyecto DigiMax para las pruebas.");
    }

    private static Path resolveMailpitExecutable(String configuredPath, Path projectRoot) {
        if (configuredPath != null && !configuredPath.isBlank()) {
            return Path.of(configuredPath).toAbsolutePath().normalize();
        }
        return projectRoot.resolve("mailpit-windows-amd64").resolve("mailpit.exe");
    }

    private static void stopProcessTree(Process process) {
        if (process == null) return;
        process.descendants().forEach(ProcessHandle::destroyForcibly);
        process.destroyForcibly();
    }

    private static String tail(Path file) {
        if (!Files.isRegularFile(file)) return "";
        try (RandomAccessFile input = new RandomAccessFile(file.toFile(), "r")) {
            long start = Math.max(0, input.length() - LOG_TAIL_BYTES);
            input.seek(start);
            if (start > 0) input.readLine();
            byte[] bytes = new byte[(int) Math.min(LOG_TAIL_BYTES, input.length() - input.getFilePointer())];
            input.readFully(bytes);
            return ANSI.matcher(new String(bytes, StandardCharsets.UTF_8)).replaceAll("");
        } catch (IOException exception) {
            return "No se pudo leer el resultado guardado.";
        }
    }

    private static String readLogFromOffset(Path file, long initialOffset) throws IOException {
        if (!Files.isRegularFile(file)) return "";
        try (RandomAccessFile input = new RandomAccessFile(file.toFile(), "r")) {
            long length = input.length();
            long start = initialOffset >= 0 && initialOffset <= length ? initialOffset : 0L;
            boolean truncated = length - start > MAX_RUN_LOG_BYTES;
            if (truncated) start = length - MAX_RUN_LOG_BYTES;

            if (start > 0) {
                input.seek(start - 1);
                int previous = input.read();
                input.seek(start);
                if (previous != '\n') {
                    int next;
                    while ((next = input.read()) != -1 && next != '\n') { }
                }
            } else {
                input.seek(start);
            }

            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int read;
            while ((read = input.read(buffer)) != -1) output.write(buffer, 0, read);
            String content = ANSI.matcher(output.toString(StandardCharsets.UTF_8)).replaceAll("");
            return truncated ? "[El log de esta ejecución superó 8 MiB; se conserva su tramo final.]\n" + content
                    : content;
        }
    }

    private static String redactSecrets(String content) {
        return BEARER_TOKEN.matcher(SECRET_ASSIGNMENT.matcher(content)
                .replaceAll("$1[REDACTED]")).replaceAll("$1[REDACTED]");
    }

    @PreDestroy
    public void shutdown() {
        RunState run = latestRun;
        if (run != null && run.process != null) stopProcessTree(run.process);
        executor.shutdownNow();
        stopManagedProcess(accessProcess);
        stopManagedProcess(correoProcess);
        stopManagedProcess(mailpitProcess);
        stopManagedProcess(transportProcess);
        stopManagedProcess(paymentsProcess);
        stopManagedProcess(walletProcess);
        stopManagedProcess(mobileProcess);
        stopManagedProcess(lectorProcess);
        stopManagedProcess(securityProcess);
        stopManagedProcess(communicationsProcess);
        accessProcess = null;
        correoProcess = null;
        mailpitProcess = null;
        transportProcess = null;
        paymentsProcess = null;
        walletProcess = null;
        mobileProcess = null;
        lectorProcess = null;
        securityProcess = null;
        communicationsProcess = null;
    }

    public synchronized void stopManagedEnvironment() {
        RunState run = latestRun;
        if (run != null && ("PREPARING".equals(run.state) || "RUNNING".equals(run.state)
                || "CAPTURING_LOGS".equals(run.state))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "No se puede detener el entorno mientras corre una prueba.");
        }
        stopManagedProcess(accessProcess);
        stopManagedProcess(correoProcess);
        stopManagedProcess(mailpitProcess);
        stopManagedProcess(transportProcess);
        stopManagedProcess(paymentsProcess);
        stopManagedProcess(walletProcess);
        stopManagedProcess(mobileProcess);
        stopManagedProcess(lectorProcess);
        stopManagedProcess(securityProcess);
        stopManagedProcess(communicationsProcess);
        accessProcess = null;
        correoProcess = null;
        mailpitProcess = null;
        transportProcess = null;
        paymentsProcess = null;
        walletProcess = null;
        mobileProcess = null;
        lectorProcess = null;
        securityProcess = null;
        communicationsProcess = null;
    }

    private static void stopManagedProcess(Process process) {
        if (process == null || !process.isAlive()) return;
        stopProcessTree(process);
        try {
            process.waitFor(3, TimeUnit.SECONDS);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
    }

    private static final class RunState {
        private final String id;
        private final String scenario;
        private final int vus;
        private final int iterations;
        private final int rechargePassages;
        private final Path script;
        private final Path logFile;
        private volatile String state = "QUEUED";
        private volatile Instant startedAt;
        private volatile Instant finishedAt;
        private volatile int exitCode = -1;
        private volatile String failure;
        private volatile Process process;
        private volatile Map<String, Long> dependencyLogOffsets;

        private RunState(String id, String scenario, int vus, int iterations, int rechargePassages,
                Path script, Path logFile) {
            this.id = id;
            this.scenario = scenario;
            this.vus = vus;
            this.iterations = iterations;
            this.rechargePassages = rechargePassages;
            this.script = script;
            this.logFile = logFile;
        }

        private RunStatus toDto() {
            long duration = startedAt == null ? 0
                    : Duration.between(startedAt, finishedAt == null ? Instant.now() : finishedAt).toMillis();
            String output = tail(logFile);
            if (failure != null) output += "\nNo se pudo iniciar k6 (" + failure + ").";
            return new RunStatus(id, scenario, vus, iterations, state, startedAt, finishedAt, duration, output);
        }
    }
}
