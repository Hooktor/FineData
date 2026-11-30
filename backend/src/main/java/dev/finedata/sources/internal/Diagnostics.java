package dev.finedata.sources.internal;

import dev.finedata.connectors.Connector.ConnectionConfig;
import dev.finedata.connectors.ConnectorManager;
import dev.finedata.connectors.ConnectorManager.Progress;
import dev.finedata.web.ApiFailure;
import jakarta.annotation.PreDestroy;
import java.security.MessageDigest;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import org.springframework.http.*;
import org.springframework.stereotype.Service;

@Service
class Diagnostics {
    record Result(UUID id, String status, List<Progress> steps, Instant createdAt, Instant expiresAt,
                  Long durationMs, String serverVersion, ProblemDetail error) {}

    private static final List<String> STAGES = List.of("NETWORK", "TLS", "AUTHENTICATION", "DATABASE");
    private final Map<UUID, Task> tasks = new ConcurrentHashMap<>();
    private final ThreadPoolExecutor workers = new ThreadPoolExecutor(2, 2, 0L, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(12), Thread.ofPlatform().daemon().name("connection-test-", 0).factory());
    private final ConnectorManager manager;
    private final SecretCipher cipher;

    Diagnostics(ConnectorManager manager, SecretCipher cipher) {
        this.manager = manager;
        this.cipher = cipher;
    }

    synchronized Result start(ConnectionConfig config, UUID sourceId, Consumer<Result> callback) {
        manager.validate(config);
        tasks.values().removeIf(Task::expired);
        if (sourceId != null && testing(sourceId)) {
            throw new ApiFailure(HttpStatus.CONFLICT, "TEST_IN_PROGRESS", "Un diagnostic est déjà en cours.");
        }
        if (tasks.size() >= 256) {
            throw busy();
        }
        var task = new Task(config, sourceId, callback);
        tasks.put(task.id, task);
        try {
            workers.execute(task);
            return task.snapshot();
        } catch (RejectedExecutionException error) {
            tasks.remove(task.id);
            throw busy();
        }
    }

    boolean testing(UUID sourceId) {
        return tasks.values().stream().anyMatch(task -> sourceId.equals(task.sourceId) && task.active());
    }

    Result read(UUID id) { return task(id).snapshot(); }

    Result cancel(UUID id) { return task(id).cancel(); }

    Instant verified(UUID id, ConnectionConfig config) {
        var task = task(id);
        if (!"SUCCEEDED".equals(task.snapshot().status())
                || !MessageDigest.isEqual(task.fingerprint, cipher.fingerprint(config))) {
            throw new ApiFailure(HttpStatus.CONFLICT, "TEST_REQUIRED", "Effectuez un test réussi avec les paramètres actuels.");
        }
        return task.completedAt;
    }

    private Task task(UUID id) {
        var task = tasks.get(id);
        if (task == null || task.expired()) {
            throw new ApiFailure(HttpStatus.NOT_FOUND, "TEST_NOT_FOUND", "Ce diagnostic a expiré ou n’existe pas.");
        }
        return task;
    }

    private ApiFailure busy() {
        return new ApiFailure(HttpStatus.TOO_MANY_REQUESTS, "DIAGNOSTICS_BUSY", "Diagnostics occupés. Réessayez dans un instant.");
    }

    @PreDestroy
    void shutdown() { workers.shutdownNow(); }

    private final class Task implements Runnable {
        private final UUID id = UUID.randomUUID();
        private final UUID sourceId;
        private final byte[] fingerprint;
        private final Instant createdAt = Instant.now();
        private final Instant expiresAt = createdAt.plus(Duration.ofMinutes(10));
        private final Map<String, Progress> stages = new LinkedHashMap<>();
        private ConnectionConfig config;
        private Consumer<Result> callback;
        private String status = "QUEUED";
        private Thread running;
        private Instant completedAt;
        private Long duration;
        private String version;
        private ProblemDetail error;

        Task(ConnectionConfig config, UUID sourceId, Consumer<Result> callback) {
            this.config = config;
            this.sourceId = sourceId;
            this.callback = callback;
            fingerprint = cipher.fingerprint(config);
            STAGES.forEach(name -> stages.put(name, new Progress(name, "PENDING", null, null)));
        }

        boolean expired() { return expiresAt.isBefore(Instant.now()); }
        synchronized boolean active() { return Set.of("QUEUED", "RUNNING", "CANCEL_REQUESTED").contains(status); }
        synchronized Result snapshot() {
            return new Result(id, status, List.copyOf(stages.values()), createdAt, expiresAt, duration, version, error);
        }

        synchronized Result cancel() {
            if (status.equals("QUEUED")) {
                workers.remove(this);
                finishCancelled();
            } else if (status.equals("RUNNING")) {
                status = "CANCEL_REQUESTED";
                running.interrupt();
            }
            return snapshot();
        }

        private void finishCancelled() {
            status = "CANCELLED";
            config = null;
            callback = null;
            completedAt = Instant.now();
            skipUnfinished("Diagnostic annulé.");
        }

        private void skipUnfinished(String reason) {
            stages.replaceAll((name, step) -> Set.of("PENDING", "RUNNING").contains(step.status())
                    ? new Progress(name, "SKIPPED", reason, null) : step);
        }

        @Override
        public void run() {
            ConnectionConfig input;
            synchronized (this) {
                if (!status.equals("QUEUED")) return;
                running = Thread.currentThread();
                status = "RUNNING";
                input = config;
                config = null;
            }
            long start = System.nanoTime();
            ConnectorManager.Outcome outcome;
            try {
                outcome = manager.diagnose(input, this::progress);
            } catch (RuntimeException exception) {
                outcome = new ConnectorManager.Outcome(false, null, "DIAGNOSTIC_FAILED", "Diagnostic interrompu.");
            }
            synchronized (this) {
                running = null;
                duration = (System.nanoTime() - start) / 1_000_000;
                if (status.equals("CANCEL_REQUESTED")) {
                    finishCancelled();
                    return;
                }
                completedAt = Instant.now();
                version = outcome.version();
                status = outcome.succeeded() ? "SUCCEEDED" : "FAILED";
                if (!outcome.succeeded()) {
                    error = new ApiFailure(HttpStatus.UNPROCESSABLE_ENTITY, outcome.code(), outcome.message()).problem();
                    skipUnfinished("Étape non exécutée.");
                }
                if (callback != null) {
                    try {
                        callback.accept(snapshot());
                    } catch (RuntimeException exception) {
                        status = "FAILED";
                        error = new ApiFailure(HttpStatus.SERVICE_UNAVAILABLE, "RESULT_NOT_SAVED",
                                "Le résultat n’a pas pu être enregistré. Réessayez.").problem();
                    } finally {
                        callback = null;
                    }
                }
            }
        }

        private synchronized void progress(Progress progress) {
            if (status.equals("RUNNING")) stages.put(progress.name(), progress);
        }
    }
}
