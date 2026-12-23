package dev.devibe;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import jakarta.annotation.PreDestroy;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

@RestController
@RequestMapping("/api/deployments")
class DeploymentController {
    record Request(String repositoryUrl, String commitSha, String appDirectory,
                   int containerPort, String healthPath, boolean publishCloud) {}
    record Job(String id, Request request, String status, String message,
               String url, String createdAt, String owner) {}
    private static final Pattern REPO = Pattern.compile("https://github\\.com/[A-Za-z0-9-]+/[A-Za-z0-9_.-]+");
    private final Path storage = Path.of(System.getProperty("devibe.storage", ".devibe")).toAbsolutePath();
    private final Map<String, Job> jobs = new ConcurrentHashMap<>();
    private final Map<String, Integer> healthFailures = new ConcurrentHashMap<>();
    private final Semaphore capacity = new Semaphore(8);
    private final java.util.concurrent.ExecutorService workers = Executors.newFixedThreadPool(2);
    private final java.util.concurrent.ScheduledExecutorService monitor = Executors.newSingleThreadScheduledExecutor();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    private final DeploymentStore store;
    private final AuthController auth;
    private final RepositoryService repositories;
    private final DeploymentConfigService config;
    private final String registry = System.getenv("DEVIBE_CLOUD_REGISTRY");
    private final String region = System.getenv("DEVIBE_CLOUD_REGION");
    private final String project = System.getenv("DEVIBE_CLOUD_PROJECT");

    DeploymentController(ObjectMapper json, AuthController auth, RepositoryService repositories, DeploymentConfigService config, DeploymentStore store) throws IOException {
        this.store = store;
        this.auth = auth;
        this.repositories = repositories;
        this.config = config;
        Files.createDirectories(storage);
        for (Job job : store.load()) jobs.put(job.id(), job);
        try (var directories = Files.list(storage)) {
            for (Path directory : directories.filter(Files::isDirectory).toList()) {
                Path state = directory.resolve("job.json");
                if (!Files.isRegularFile(state)) continue;
                Job job = json.readValue(state.toFile(), Job.class);
                if (!jobs.containsKey(job.id())) save(job);
            }
        }
        for (Job job : jobs.values()) {
            if (!List.of("RUNNING", "DEPLOYED", "UNHEALTHY", "FAILED", "STOPPED").contains(job.status())) {
                update(job.id(), "FAILED", "Server restarted during operation. Stop this deployment to clean up resources.", null);
            }
        }
        monitor.scheduleWithFixedDelay(this::monitorContainers, 10, 15, TimeUnit.SECONDS);
    }

    @GetMapping
    List<Job> list(HttpServletRequest request) {
        String owner = account(request);
        return jobs.values().stream().filter(job -> belongsTo(job, owner)).sorted(Comparator.comparing(Job::createdAt).reversed()).toList();
    }

    @GetMapping("/capabilities")
    Map<String, Boolean> capabilities() {
        return Map.of("cloudConfigured", registry != null && region != null && project != null);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    Job create(@RequestBody Request request, HttpServletRequest servletRequest) throws IOException {
        validate(request);
        if (!capacity.tryAcquire()) throw error(HttpStatus.TOO_MANY_REQUESTS, "Deployment queue is full.");
        String id = UUID.randomUUID().toString();
        Job job = new Job(id, request, "QUEUED", "Waiting for a worker", null, Instant.now().toString(), account(servletRequest));
        try {
            Files.createDirectories(storage.resolve(id));
            save(job);
            workers.submit(() -> {
                try { deploy(job); }
                finally { capacity.release(); }
            });
            return job;
        } catch (IOException | RuntimeException exception) {
            capacity.release();
            throw exception;
        }
    }

    @GetMapping("/{id}")
    Job get(@PathVariable String id, HttpServletRequest request) {
        return ownedJob(id, request);
    }

    private String account(HttpServletRequest request) {
        return (String) request.getSession(false).getAttribute(AuthController.ACCOUNT);
    }

    private boolean belongsTo(Job job, String email) {
        return email.equals(job.owner() == null ? auth.primaryEmail() : job.owner());
    }

    private Job ownedJob(String id, HttpServletRequest request) {
        Job job = get(id);
        if (!belongsTo(job, account(request))) throw error(HttpStatus.NOT_FOUND, "Deployment not found.");
        return job;
    }

    private Job get(String id) {
        Job job = jobs.get(id);
        if (job == null) throw error(HttpStatus.NOT_FOUND, "Deployment not found.");
        return job;
    }

    @GetMapping("/{id}/events")
    List<DeploymentStore.Event> events(@PathVariable String id, HttpServletRequest request) throws IOException {
        ownedJob(id, request);
        return store.events(id);
    }

    @GetMapping("/{id}/logs")
    Map<String, String> logs(@PathVariable String id, HttpServletRequest request) throws IOException {
        Job job = ownedJob(id, request);
        Path log = directory(job).resolve("build.log");
        String output = Files.exists(log) ? tail(log) : store.logs(job.id());
        if (List.of("RUNNING", "DEPLOYED", "UNHEALTHY").contains(job.status())) {
            try {
                output += "\n--- Container logs ---\n" + capture("docker", "logs", "--tail", "100", container(job));
            } catch (Exception exception) {
                output += "\nContainer logs unavailable: " + exception.getMessage();
            }
        }
        return Map.of("logs", output);
    }

    @PostMapping("/{id}/stop")
    synchronized Job stop(@PathVariable String id, HttpServletRequest request) throws IOException {
        Job job = ownedJob(id, request);
        if (job.status().equals("STOPPED")) return job;
        if (!List.of("RUNNING", "DEPLOYED", "UNHEALTHY", "FAILED").contains(job.status())) {
            throw error(HttpStatus.CONFLICT, "Wait for the current deployment operation to finish.");
        }
        if (!capacity.tryAcquire()) throw error(HttpStatus.TOO_MANY_REQUESTS, "Deployment queue is full.");
        try {
            update(id, "STOPPING", "Removing deployment resources", null);
            workers.submit(() -> {
                try {
                    if (job.request().publishCloud() && Files.exists(directory(job).resolve("cloud-attempted"))) {
                        run(job, 180, "gcloud", "run", "services", "delete", container(job),
                                "--project", project, "--region", region, "--quiet");
                        Files.deleteIfExists(directory(job).resolve("cloud-attempted"));
                    }
                    if (Files.exists(directory(job).resolve("container-attempted"))) {
                        if (containerExists(job)) {
                            Files.writeString(directory(job).resolve("build.log"), "\n--- Final container logs ---\n" +
                                    capture("docker", "logs", "--tail", "100", container(job)),
                                    java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
                        }
                        removeContainer(job);
                    }
                    update(id, "STOPPED", "Deployment stopped", null);
                } catch (Exception exception) {
                    fail(job, exception);
                } finally { capacity.release(); }
            });
            return get(id);
        } catch (IOException | RuntimeException exception) {
            capacity.release();
            throw exception;
        }
    }

    private void validate(Request request) {
        if (request.repositoryUrl() == null || !REPO.matcher(request.repositoryUrl()).matches()
                || request.commitSha() == null || !request.commitSha().matches("[a-f0-9]{40}")
                || request.appDirectory() == null || request.appDirectory().isBlank()
                || request.containerPort() < 1 || request.containerPort() > 65535
                || request.healthPath() == null || !request.healthPath().matches("/[A-Za-z0-9/_~.%?=&+-]*")
                || request.healthPath().startsWith("//")) {
            throw error(HttpStatus.BAD_REQUEST, "Invalid repository, revision, directory, port or health path.");
        }
        Path path = Path.of(request.appDirectory());
        if (path.isAbsolute() || path.normalize().startsWith("..")) throw error(HttpStatus.BAD_REQUEST, "Invalid application directory.");
        if (request.publishCloud() && !(registry != null && region != null && project != null)) {
            throw error(HttpStatus.BAD_REQUEST, "Cloud Run publishing is not configured.");
        }
    }

    private void deploy(Job job) {
        try {
            Request request = job.request();
            update(job.id(), "VERIFYING", "Checking Docker availability", null);
            run(job, 20, "docker", "info");
            update(job.id(), "CLONING", "Fetching exact repository revision", null);
            Path app = repositories.checkout(request.repositoryUrl(), request.commitSha(), request.appDirectory(),
                    directory(job).resolve("source"), (timeout, command) -> run(job, timeout, command));
            update(job.id(), "CONFIGURING", "Preparing Dockerfile", null);
            Path dockerfile = config.prepareDockerfile(app, directory(job), request.containerPort());
            update(job.id(), "BUILDING", "Building application image", null);
            var build = new ArrayList<>(List.of("docker", "build", "-t", container(job), "-f", dockerfile.toString()));
            if (request.publishCloud()) build.addAll(List.of("--platform", "linux/amd64"));
            build.add(app.toString());
            run(job, 900, build.toArray(String[]::new));
            update(job.id(), "STARTING", "Starting isolated container", null);
            Files.createFile(directory(job).resolve("container-attempted"));
            run(job, 60, "docker", "run", "-d", "--name", container(job), "--memory", "768m",
                    "--cpus", "1", "--pids-limit", "128", "--cap-drop", "ALL", "--security-opt", "no-new-privileges",
                    "-e", "PORT=" + request.containerPort(), "-e", "SERVER_PORT=" + request.containerPort(),
                    "-p", "127.0.0.1::" + request.containerPort(), container(job));
            String mapping = capture("docker", "port", container(job), request.containerPort() + "/tcp").strip();
            if (!mapping.matches("127\\.0\\.0\\.1:[0-9]+")) throw new IOException("Unexpected Docker port mapping: " + mapping);
            String localUrl = "http://" + mapping;
            update(job.id(), "HEALTH_CHECKING", "Waiting for HTTP readiness", null);
            awaitHealth(localUrl, request.healthPath());
            if (request.publishCloud()) {
                update(job.id(), "PUBLISHING", "Publishing validated image to Cloud Run", null);
                String image = registry + "/" + container(job) + ":latest";
                run(job, 60, "docker", "tag", container(job), image);
                run(job, 900, "docker", "push", image);
                Files.createFile(directory(job).resolve("cloud-attempted"));
                run(job, 300, "gcloud", "run", "deploy", container(job), "--image", image,
                        "--port", String.valueOf(request.containerPort()), "--region", region,
                        "--project", project, "--allow-unauthenticated", "--quiet");
                String url = capture("gcloud", "run", "services", "describe", container(job),
                        "--region", region, "--project", project, "--format=value(status.url)").strip();
                if (!url.startsWith("https://")) throw new IOException("Cloud Run did not provide an HTTPS URL.");
                awaitHealth(url, request.healthPath());
                update(job.id(), "DEPLOYED", "Cloud application is healthy", url);
            } else {
                update(job.id(), "RUNNING", "Local application is healthy", localUrl);
            }
        } catch (Exception exception) {
            try {
                if (Files.exists(directory(job).resolve("container-attempted")) && containerExists(job)) {
                    Files.writeString(directory(job).resolve("build.log"), "\n--- Container logs ---\n" +
                            capture("docker", "logs", "--tail", "100", container(job)),
                            java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
                    removeContainer(job);
                }
            } catch (Exception cleanup) {
                exception.addSuppressed(cleanup);
            }
            fail(job, exception);
        }
    }

    private void monitorContainers() {
        for (Job job : jobs.values()) {
            if (!List.of("RUNNING", "DEPLOYED", "UNHEALTHY").contains(job.status()) || job.url() == null) {
                healthFailures.remove(job.id());
                continue;
            }
            try {
                if (!job.request().publishCloud()) {
                    String running = capture("docker", "ps", "--filter",
                            "name=^/" + container(job) + "$", "--format", "{{.Names}}").strip();
                    if (running.isEmpty()) {
                        synchronized (this) {
                            if (get(job.id()).equals(job)) update(job.id(), "FAILED", "Application container stopped unexpectedly.", null);
                        }
                        continue;
                    }
                }
                boolean healthy = probeHealth(job.url(), job.request().healthPath());
                synchronized (this) {
                    if (!get(job.id()).equals(job)) continue;
                    if (healthy) {
                        healthFailures.remove(job.id());
                        if (job.status().equals("UNHEALTHY")) {
                            update(job.id(), job.request().publishCloud() ? "DEPLOYED" : "RUNNING",
                                    "Application health recovered.", job.url());
                        }
                    } else if (healthFailures.merge(job.id(), 1, Integer::sum) >= 3
                            && !job.status().equals("UNHEALTHY")) {
                        update(job.id(), "UNHEALTHY", "Three consecutive HTTP health checks failed.", job.url());
                    }
                }
            } catch (Exception ignored) {
                // Retry transient Docker or database errors on the next monitoring cycle.
            }
        }
    }

    private boolean probeHealth(String url, String path) throws InterruptedException {
        try {
            var probe = HttpRequest.newBuilder(URI.create(url + path)).timeout(Duration.ofSeconds(4)).GET().build();
            int status = http.send(probe, HttpResponse.BodyHandlers.discarding()).statusCode();
            return status >= 200 && status < 300;
        } catch (IOException ignored) {
            return false;
        }
    }

    private void awaitHealth(String url, String path) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(90);
        while (System.nanoTime() < deadline) {
            if (probeHealth(url, path)) return;
            Thread.sleep(2000);
        }
        throw new IOException("Application health check timed out.");
    }

    private String container(Job job) { return "devibe-" + job.id(); }
    private Path directory(Job job) { return storage.resolve(job.id()); }

    private boolean containerExists(Job job) throws Exception {
        return !capture("docker", "ps", "-a", "--filter", "name=^/" + container(job) + "$", "--format", "{{.Names}}").isBlank();
    }

    private void removeContainer(Job job) throws Exception {
        if (containerExists(job)) run(job, 60, "docker", "rm", "-f", container(job));
    }

    private void run(Job job, int seconds, String... command) throws Exception {
        Path log = directory(job).resolve("build.log");
        var builder = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.appendTo(log.toFile()));
        execute(builder, seconds);
    }

    private String capture(String... command) throws Exception {
        Path output = Files.createTempFile(storage, "command-", ".log");
        try {
            execute(new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(output.toFile()), 30);
            return tail(output);
        } finally { Files.deleteIfExists(output); }
    }

    private void execute(ProcessBuilder builder, int seconds) throws Exception {
        builder.environment().remove("GIT_ASKPASS");
        builder.environment().put("GIT_TERMINAL_PROMPT", "0");
        Process process;
        try { process = builder.start(); }
        catch (IOException exception) { throw new IOException("Cannot start " + builder.command().getFirst() + ". Install and configure it.", exception); }
        try {
            if (!process.waitFor(seconds, TimeUnit.SECONDS)) throw new IOException(builder.command().getFirst() + " timed out.");
            if (process.exitValue() != 0) throw new IOException(builder.command().getFirst() + " exited with code " + process.exitValue() + ". See logs.");
        } finally {
            if (process.isAlive()) process.destroyForcibly();
        }
    }

    private String tail(Path file) throws IOException {
        if (!Files.exists(file)) return "";
        try (var channel = java.nio.channels.FileChannel.open(file)) {
            long length = Math.min(channel.size(), 64000);
            channel.position(channel.size() - length);
            var buffer = java.nio.ByteBuffer.allocate((int) length);
            while (buffer.hasRemaining() && channel.read(buffer) > 0) { }
            buffer.flip();
            return java.nio.charset.StandardCharsets.UTF_8.decode(buffer).toString();
        }
    }

    private synchronized void update(String id, String status, String message, String url) throws IOException {
        Job old = get(id);
        save(new Job(id, old.request(), status, message, url, old.createdAt(), old.owner()));
    }

    private synchronized void save(Job job) throws IOException {
        Path log = directory(job).resolve("build.log");
        store.save(job, Files.exists(log) ? tail(log) : store.logs(job.id()));
        jobs.put(job.id(), job);
    }

    private void fail(Job job, Exception exception) {
        try { update(job.id(), "FAILED", exception.getMessage() == null ? exception.toString() : exception.getMessage(), null); }
        catch (IOException persistence) { throw new IllegalStateException(persistence); }
    }

    private static ResponseStatusException error(HttpStatus status, String message) {
        return new ResponseStatusException(status, message);
    }

    @ExceptionHandler(ResponseStatusException.class)
    ProblemDetail problem(ResponseStatusException exception) {
        return ProblemDetail.forStatusAndDetail(exception.getStatusCode(), exception.getReason());
    }

    @PreDestroy
    void shutdown() { monitor.shutdownNow(); workers.shutdownNow(); }
}
