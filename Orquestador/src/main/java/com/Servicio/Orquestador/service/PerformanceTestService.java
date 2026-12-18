package com.Servicio.Orquestador.service;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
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
    private static final int LOG_TAIL_BYTES = 64 * 1024;
    private static final long PROCESS_TIMEOUT_MINUTES = 12;

    public record Dependency(String name, boolean available, String detail) { }
    public record Readiness(boolean enabled, boolean loginReady, boolean registrationReady,
            String databaseName, List<Dependency> dependencies, RunStatus latestRun) { }
    public record RunRequest(String scenario, int vus, int iterations, String email, String password,
            boolean confirmHighVolume, boolean confirmTestDatabase) { }
    public record RunStatus(String id, String scenario, int vus, int iterations, String state,
            Instant startedAt, Instant finishedAt, long durationMs, String output) { }

    private final boolean enabled;
    private final String k6Executable;
    private final String accessUrl;
    private final String correoUrl;
    private final String mailpitUrl;
    private final String accessDatabase;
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

    public PerformanceTestService(
            @Value("${orquestador.pruebas.enabled:false}") boolean enabled,
            @Value("${orquestador.pruebas.k6:k6}") String k6Executable,
            @Value("${orquestador.pruebas.access-url:http://127.0.0.1:8080}") String accessUrl,
            @Value("${orquestador.pruebas.correo-url:http://127.0.0.1:8084}") String correoUrl,
            @Value("${orquestador.pruebas.mailpit-url:http://127.0.0.1:8025}") String mailpitUrl,
            @Value("${orquestador.pruebas.access-mongodb-uri:${ACCESO_MONGODB_URI:mongodb://localhost:27017/digitrans_acceso}}") String mongoUri,
            @Value("${orquestador.pruebas.max-vus:100}") int maxVus,
            @Value("${orquestador.pruebas.max-iterations:100}") int maxIterations,
            @Value("${orquestador.raiz:..}") String rootProperty) throws IOException {
        this.enabled = enabled;
        this.k6Executable = k6Executable;
        this.accessUrl = requireLoopback(accessUrl, "Acceso");
        this.correoUrl = requireLoopback(correoUrl, "Correo");
        this.mailpitUrl = requireLoopback(mailpitUrl, "Mailpit");
        this.accessDatabase = databaseName(mongoUri);
        this.maxVus = Math.max(1, Math.min(100, maxVus));
        this.maxIterations = Math.max(1, Math.min(100, maxIterations));
        this.projectRoot = resolveProjectRoot(rootProperty);
        this.logsDirectory = projectRoot.resolve("Orquestador").resolve("logs").resolve("performance");
        Files.createDirectories(logsDirectory);
    }

    public Readiness readiness() {
        List<Dependency> dependencies = new ArrayList<>();
        boolean k6Ready = checkK6();
        boolean accessReady = checkHttp(accessUrl + "/login", 200);
        boolean correoReady = checkHttp(correoUrl + "/api/emails", 405);
        boolean mailpitReady = checkHttp(mailpitUrl + "/api/v1/messages?limit=1", 200);
        boolean databaseSafe = isTestDatabase(accessDatabase);

        dependencies.add(new Dependency("Pruebas habilitadas", enabled,
                enabled ? "Activadas por configuracion local" : "Activa ORQUESTADOR_TESTS_ENABLED=true para habilitarlas"));
        dependencies.add(new Dependency("k6", k6Ready,
                k6Ready ? "Ejecutable disponible" : "No se encontro k6; revisa PATH o K6_EXECUTABLE"));
        dependencies.add(new Dependency("Acceso", accessReady,
                accessReady ? "Login responde en localhost" : "Inicia Acceso en el puerto configurado"));
        dependencies.add(new Dependency("Correo", correoReady,
                correoReady ? "Servicio responde en localhost" : "Inicia Correo con el perfil loadtest"));
        dependencies.add(new Dependency("Mailpit", mailpitReady,
                mailpitReady ? "SMTP/API locales disponibles" : "Inicia mailpit.exe en los puertos 1025 y 8025"));
        dependencies.add(new Dependency("Base de datos de pruebas", databaseSafe,
                databaseSafe ? "Nombre detectado: " + accessDatabase : "URI no indica una base con nombre test, prueba o loadtest"));

        boolean loginReady = enabled && k6Ready && accessReady;
        boolean registrationReady = loginReady && correoReady && mailpitReady && databaseSafe;
        return new Readiness(enabled, loginReady, registrationReady, accessDatabase, List.copyOf(dependencies), status());
    }

    public synchronized RunStatus start(RunRequest request) {
        if (!enabled) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Las pruebas están deshabilitadas. Configura ORQUESTADOR_TESTS_ENABLED=true.");
        }
        if (request == null || request.scenario() == null
                || !(request.scenario().equals("login") || request.scenario().equals("registration"))) {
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
        if (request.password() == null || request.password().length() < 8 || request.password().length() > 200) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La contraseña de prueba debe tener entre 8 y 200 caracteres.");
        }
        if (request.scenario().equals("login")
                && (request.email() == null || !EMAIL.matcher(request.email().trim()).matches())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Indica un correo válido de una cuenta de prueba.");
        }

        Readiness ready = readiness();
        if (request.scenario().equals("login") && !ready.loginReady()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Acceso o k6 no está listo para la prueba.");
        }
        if (request.scenario().equals("registration")
                && (!ready.registrationReady() || !request.confirmTestDatabase())) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "El registro requiere Correo, Mailpit, base de pruebas detectada y confirmación explícita.");
        }
        if (latestRun != null && ("RUNNING".equals(latestRun.state) || "QUEUED".equals(latestRun.state))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Ya hay una prueba en ejecución.");
        }

        String id = UUID.randomUUID().toString();
        Path script = projectRoot.resolve("scripts").resolve("performance")
                .resolve(request.scenario().equals("login") ? "login.js" : "registration.js");
        if (!Files.isRegularFile(script)) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "No se encontró el script k6 permitido.");
        }
        RunState run = new RunState(id, request.scenario(), request.vus(), request.iterations(), script,
                logsDirectory.resolve(id + ".log"));
        latestRun = run;
        executor.submit(() -> execute(run, request.email(), request.password()));
        return run.toDto();
    }

    public RunStatus status() {
        RunState run = latestRun;
        return run == null ? new RunStatus("", "", 0, 0, "IDLE", null, null, 0, "") : run.toDto();
    }

    private void execute(RunState run, String email, String password) {
        run.startedAt = Instant.now();
        run.state = "RUNNING";
        try {
            List<String> command = List.of(k6Executable, "run", run.script.toString());
            ProcessBuilder builder = new ProcessBuilder(command)
                    .directory(projectRoot.toFile())
                    .redirectErrorStream(true)
                    .redirectOutput(run.logFile.toFile());
            configureChildEnvironment(builder, run, email, password);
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
            run.failure = exception.getClass().getSimpleName();
        } finally {
            run.finishedAt = Instant.now();
            run.process = null;
        }
    }

    private void configureChildEnvironment(ProcessBuilder builder, RunState run, String email, String password) {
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
        environment.put("BASE_URL", accessUrl);
        environment.put("VUS", Integer.toString(run.vus));
        environment.put("ITERATIONS", Integer.toString(run.iterations));
        if (run.vus > 5 || run.iterations > 5) environment.put("ALLOW_HIGH_VOLUME", "true");
        if ("login".equals(run.scenario)) {
            environment.put("LOGIN_EMAIL", email);
            environment.put("LOGIN_PASSWORD", password);
        } else {
            environment.put("MAILPIT_URL", mailpitUrl);
            environment.put("REGISTRATION_PASSWORD", password);
            environment.put("REGISTRATION_EMAIL_DOMAIN", "example.test");
            environment.put("ALLOW_REGISTRATION_TEST_DATA", "true");
            environment.put("MAIL_WAIT_MS", "30000");
        }
    }

    private static void put(Map<String, String> environment, String key, String value) {
        if (value != null && !value.isBlank()) environment.put(key, value);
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

    @PreDestroy
    public void shutdown() {
        RunState run = latestRun;
        if (run != null && run.process != null) stopProcessTree(run.process);
        executor.shutdownNow();
    }

    private static final class RunState {
        private final String id;
        private final String scenario;
        private final int vus;
        private final int iterations;
        private final Path script;
        private final Path logFile;
        private volatile String state = "QUEUED";
        private volatile Instant startedAt;
        private volatile Instant finishedAt;
        private volatile int exitCode = -1;
        private volatile String failure;
        private volatile Process process;

        private RunState(String id, String scenario, int vus, int iterations, Path script, Path logFile) {
            this.id = id;
            this.scenario = scenario;
            this.vus = vus;
            this.iterations = iterations;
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
