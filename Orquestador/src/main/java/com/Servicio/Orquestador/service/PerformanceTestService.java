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

    public PerformanceTestService(
            @Value("${orquestador.pruebas.enabled:false}") boolean enabled,
            @Value("${orquestador.pruebas.k6:k6}") String k6Executable,
            @Value("${orquestador.pruebas.access-url:http://127.0.0.1:8180}") String accessUrl,
            @Value("${orquestador.pruebas.correo-url:http://127.0.0.1:8084}") String correoUrl,
            @Value("${orquestador.pruebas.mailpit-url:http://127.0.0.1:8025}") String mailpitUrl,
            @Value("${orquestador.pruebas.access-mongodb-uri:${ACCESO_MONGODB_URI:mongodb://localhost:27017/digitrans_acceso}}") String mongoUri,
            @Value("${orquestador.pruebas.mailpit-executable:}") String mailpitExecutable,
            @Value("${orquestador.pruebas.max-vus:100}") int maxVus,
            @Value("${orquestador.pruebas.max-iterations:100}") int maxIterations,
            @Value("${orquestador.raiz:..}") String rootProperty) throws IOException {
        this.enabled = enabled;
        this.k6Executable = k6Executable;
        this.accessUrl = requireLoopback(accessUrl, "Acceso");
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
        boolean accessResponds = checkHttp(accessUrl + "/login", 200);
        boolean accessOwned = accessProcess != null && accessProcess.isAlive() && accessResponds;
        boolean accessCanStart = !accessResponds && !isPortOpen(portOf(accessUrl))
                && accessDatabaseIsSafe() && hasProcessEnvironment("APP_JWT_SECRET");
        boolean correoRunning = checkHttp(correoUrl + "/api/internal/test-mode", 200);
        boolean correoCanStart = !correoRunning && !isPortOpen(portOf(correoUrl))
                && hasProcessEnvironment("MAIL_SERVICE_API_KEY");
        boolean mailpitRunning = checkHttp(mailpitUrl + "/api/v1/messages?limit=1", 200);
        boolean mailpitCanStart = !mailpitRunning && !isPortOpen(portOf(mailpitUrl))
                && mailpitExecutable != null && Files.isRegularFile(mailpitExecutable);
        boolean databaseSafe = isTestDatabase(accessDatabase);

        dependencies.add(new Dependency("Pruebas habilitadas", enabled,
                enabled ? "Activadas por configuracion local" : "Activa ORQUESTADOR_TESTS_ENABLED=true para habilitarlas"));
        dependencies.add(new Dependency("k6", k6Ready,
                k6Ready ? "Ejecutable disponible" : "No se encontro k6; revisa PATH o K6_EXECUTABLE"));
        dependencies.add(new Dependency("Acceso", accessOwned || accessCanStart,
                accessOwned ? "Instancia aislada iniciada y controlada por Orquestador"
                        : accessResponds ? "Puerto de pruebas ocupado por instancia no controlada; se bloqueara por seguridad"
                                : accessCanStart ? "Se iniciara en el puerto local 8180 al ejecutar"
                                        : "Falta URI de pruebas o APP_JWT_SECRET en el entorno de Orquestador"));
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

        boolean loginReady = enabled && k6Ready && databaseSafe && accessDatabaseIsSafe()
                && (accessOwned || accessCanStart);
        boolean registrationReady = loginReady && (correoRunning || correoCanStart)
                && (mailpitRunning || mailpitCanStart);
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
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "No se puede preparar Acceso/k6; revisa las dependencias y la base de pruebas.");
        }
        if (request.scenario().equals("registration")
                && (!ready.registrationReady() || !request.confirmTestDatabase())) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "No se puede preparar Correo/Mailpit o falta confirmar la base aislada de pruebas.");
        }
        if (latestRun != null && List.of("PREPARING", "RUNNING", "QUEUED").contains(latestRun.state)) {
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
        run.state = "PREPARING";
        try {
            ensureAccess();
            if ("registration".equals(run.scenario)) {
                ensureMailpit();
                ensureTestCorreo();
            }
            run.state = "RUNNING";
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
            run.failure = safeFailure(exception);
        } catch (RuntimeException exception) {
            run.state = "FAILED";
            run.failure = exception.getMessage() == null
                    ? exception.getClass().getSimpleName() : exception.getMessage();
        } finally {
            run.finishedAt = Instant.now();
            run.process = null;
        }
    }

    private synchronized void ensureAccess() throws IOException, InterruptedException {
        if (accessProcess != null && accessProcess.isAlive()) {
            awaitHttp(accessUrl + "/login", 200, 90, accessProcess, "Acceso de pruebas");
            return;
        }
        if (!accessDatabaseIsSafe() || !hasProcessEnvironment("APP_JWT_SECRET")) {
            throw new IllegalStateException("Falta la URI de MongoDB de pruebas o APP_JWT_SECRET.");
        }
        if (checkHttp(accessUrl + "/login", 200)) {
            throw new IllegalStateException("El puerto de Acceso de pruebas ya lo usa una instancia que Orquestador no inició; se detuvo por seguridad.");
        }

        ProcessBuilder builder = gradleBootRun(projectRoot.resolve("Acceso"), "acceso-test.log", null);
        Map<String, String> environment = builder.environment();
        addGradleEnvironment(environment);
        environment.remove("SPRING_PROFILES_ACTIVE");
        environment.put("SERVER_PORT", portOf(accessUrl));
        environment.put("SERVER_ADDRESS", "127.0.0.1");
        environment.put("ACCESO_MONGODB_URI", accessMongoUri);
        environment.put("MAIL_SERVICE_URL", correoUrl);
        environment.put("APP_JWT_SECRET", System.getenv("APP_JWT_SECRET"));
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

    private ProcessBuilder gradleBootRun(Path directory, String logName, String profileArgument) {
        List<String> command = new ArrayList<>(List.of("cmd.exe", "/c", "gradlew.bat", "--no-daemon", "bootRun"));
        if (profileArgument != null) command.add(profileArgument);
        return new ProcessBuilder(command).directory(directory.toFile()).redirectErrorStream(true)
                .redirectOutput(logsDirectory.resolve(logName).toFile());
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
        String[] keys = {"PATH", "SystemRoot", "WINDIR", "SystemDrive", "ComSpec", "TEMP", "TMP", "USERPROFILE"};
        Map<String, String> current = new java.util.HashMap<>(environment);
        environment.clear();
        for (String key : keys) {
            String value = current.get(key);
            if (value != null && !value.isBlank()) environment.put(key, value);
        }
    }

    private static void copyEnvironment(String key, Map<String, String> target) {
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

    @PreDestroy
    public void shutdown() {
        RunState run = latestRun;
        if (run != null && run.process != null) stopProcessTree(run.process);
        executor.shutdownNow();
        stopManagedProcess(accessProcess);
        stopManagedProcess(correoProcess);
        stopManagedProcess(mailpitProcess);
        accessProcess = null;
        correoProcess = null;
        mailpitProcess = null;
    }

    public synchronized void stopManagedEnvironment() {
        RunState run = latestRun;
        if (run != null && ("PREPARING".equals(run.state) || "RUNNING".equals(run.state))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "No se puede detener el entorno mientras corre una prueba.");
        }
        stopManagedProcess(accessProcess);
        stopManagedProcess(correoProcess);
        stopManagedProcess(mailpitProcess);
        accessProcess = null;
        correoProcess = null;
        mailpitProcess = null;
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
