package dev.finedata.catalog.internal;

import static dev.finedata.catalog.internal.IcebergData.*;
import static dev.finedata.catalog.internal.IcebergSql.*;
import static dev.finedata.catalog.internal.Publication.identifier;
import static dev.finedata.catalog.internal.IcebergReader.scalar;

import dev.finedata.ingestion.BenchmarkIngestion;
import dev.finedata.web.ApiFailure;
import java.sql.*;
import java.time.Duration;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

@Service
@ConditionalOnProperty(name="finedata.iceberg-enabled", havingValue="true")
class IcebergWorker {
    private static final System.Logger LOG = System.getLogger(IcebergWorker.class.getName());
    private final IcebergStore store;
    private final CatalogStore catalog;
    private final BenchmarkIngestion ingestion;
    private final TrinoAccess trino;
    private final JsonMapper json;
    private volatile boolean ready;

    IcebergWorker(IcebergStore store, CatalogStore catalog, BenchmarkIngestion ingestion, TrinoAccess trino, JsonMapper json) {
        this.store = store;
        this.catalog = catalog;
        this.ingestion = ingestion;
        this.trino = trino;
        this.json = json;
    }

    @EventListener(ApplicationReadyEvent.class)
    void recover() { store.recover(); ready = true; }

    @Scheduled(fixedDelay=700, scheduler="icebergScheduler")
    void poll() {
        if (!ready) return;
        UUID id = store.claim();
        if (id == null) return;
        try {
            run(id);
        } catch (InterruptedException error) {
            fail(id, "Exécution interrompue.");
            Thread.currentThread().interrupt();
        } catch (Exception error) {
            if (error instanceof SQLException sql) {
                LOG.log(System.Logger.Level.WARNING, "Iceberg operation {0}: SQLState {1}, vendor code {2}", id, sql.getSQLState(), sql.getErrorCode());
            }
            fail(id, error instanceof ApiFailure ? error.getMessage() : "La publication Iceberg a échoué. Consultez son état.");
        }
    }

    @Scheduled(fixedDelay=30000, scheduler="icebergScheduler")
    void reconcile() {
        if (!ready) return;
        for (var id : store.uncertain()) {
            try {
                var task = store.task(id);
                var job = task.operation().jobId();
                try (var connection = trino.icebergWriter(); var statement = connection.createStatement()) {
                    statement.setQueryTimeout(30);
                    verify(statement, task, job == null ? null : catalog.run(job).dataset());
                }
            } catch (SQLException | RuntimeException unresolved) {
                // Only read metadata/data here. An unproven write is never issued again.
            }
        }
    }

    private void fail(UUID id, String message) {
        var task = store.task(id);
        store.failed(id, task.attempted(), task.attempted()
                ? "Résultat de l’écriture à vérifier. Aucun rejeu automatique." : message);
    }

    private void run(UUID id) throws SQLException, InterruptedException {
        var task = store.task(id);
        var op = task.operation();
        Table table = store.table(op.tableId(), op.kind() != Kind.CREATE);
        CatalogData.Dataset dataset = null;
        if (op.kind() != Kind.ADD_COLUMN) {
            UUID job = op.jobId();
            if (job == null) {
                var request = json.treeToValue(task.payload(), Create.class);
                job = ingestion.enqueue(request.ingestion(), "iceberg:" + op.id());
                store.job(id, job, null);
            }
            dataset = awaitPublished(job);
            var time = ingestion.result(job).path("metrics").path("duration_ms");
            store.job(id, job, time.isNumber() ? time.asLong() : null);
            validateStage(dataset);
        }

        try (var connection = trino.icebergWriter(); var statement = connection.createStatement()) {
            statement.setQueryTimeout(120);
            Long baseline = op.kind() == Kind.CREATE ? null : IcebergReader.current(statement, table.id());
            String sql;
            if (op.kind() == Kind.ADD_COLUMN) {
                var column = json.treeToValue(task.payload(), AddColumn.class);
                if (columnType(statement, table.id(), column.name()) != null) throw invalid("Cette colonne existe déjà.");
                sql = "ALTER TABLE " + table(table.id()) + " ADD COLUMN "
                        + identifier(column.name()) + " " + type(column.type());
            } else {
                verifyTimestampPrecision(statement, dataset);
                if (op.kind() == Kind.CREATE) {
                    sql = create(table, dataset);
                    statement.execute("CREATE SCHEMA IF NOT EXISTS " + SCHEMA);
                } else {
                    checkCompatible(catalog.run(table.sourceJob()).dataset(), dataset);
                    sql = append(table.id(), dataset);
                }
            }
            store.attempt(id, baseline);
            long start = System.nanoTime();
            statement.execute(sql);
            store.written(id, elapsed(start));
            verify(statement, store.task(id), dataset);
        }
    }

    private void verify(Statement statement, Task task, CatalogData.Dataset dataset) throws SQLException {
        long start = System.nanoTime();
        UUID id = task.operation().tableId();
        long observed = IcebergReader.current(statement, id);
        if (task.operation().kind() == Kind.ADD_COLUMN) {
            var column = json.treeToValue(task.payload(), AddColumn.class);
            var declared = columnType(statement, id, column.name());
            if (!Long.valueOf(observed).equals(task.baseline()) || declared == null
                    || !declared.replace(" ", "").equalsIgnoreCase(type(column.type()))
                    || scalar(statement, "SELECT count(*) FROM " + table(id) + " WHERE "
                            + identifier(column.name()) + " IS NOT NULL") != 0) {
                throw invalid("L’évolution de schéma n’a pas pu être vérifiée.");
            }
        } else {
            var current = IcebergReader.snapshots(statement, id, " WHERE snapshot_id=" + observed).getFirst();
            String expectedParent = task.baseline() == null ? null : task.baseline().toString();
            if (!java.util.Objects.equals(expectedParent, current.parentId()) || !"append".equals(current.operation())
                    || scalar(statement, multiset(id, observed, task.baseline(), dataset)) != 0) {
                throw invalid("Le contenu du snapshot diffère du lot attendu.");
            }
        }
        store.complete(task, observed, elapsed(start));
    }

    private CatalogData.Dataset awaitPublished(UUID job) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofMinutes(20).toNanos();
        do {
            var status = ingestion.job(job).path("status").asText();
            if ("FAILED".equals(status)) throw invalid("L’ingestion du lot est en échec.");
            if ("COMPLETED".equals(status)) {
                try {
                    var dataset = catalog.run(job).dataset();
                    if ("PUBLISHED".equals(dataset.state())) return dataset;
                    if ("FAILED".equals(dataset.state())) throw invalid("La vérification du lot de staging est en échec.");
                } catch (ApiFailure error) {
                    if (error.status().value() != 404) throw error;
                }
            }
            Thread.sleep(500);
        } while (System.nanoTime() < deadline);
        throw invalid("Le lot de staging n’est pas disponible dans le délai imparti.");
    }

    private static void validateStage(CatalogData.Dataset dataset) {
        if (!dataset.format().equals("PARQUET") || dataset.rows() == 0
                || dataset.checks().stream().noneMatch(check -> check.name().equals("OBJECT_SHA256") && check.status().equals("PASS"))
                || dataset.checks().stream().anyMatch(check -> check.required() && !check.status().equals("PASS"))) {
            throw invalid("Iceberg exige un lot Parquet non vide dont les contrôles d’intégrité ont réussi.");
        }
    }

    private static void verifyTimestampPrecision(Statement statement, CatalogData.Dataset dataset) throws SQLException {
        for (var field : dataset.fields()) {
            if (!field.type().equals("TIMESTAMP")) continue;
            var name = identifier(field.name());
            if (scalar(statement, "SELECT count(*) FROM " + source(dataset) + " WHERE " + name
                    + " IS DISTINCT FROM CAST(" + name + " AS timestamp(6))") != 0) {
                throw invalid("Un horodatage dépasse la précision microseconde d’Iceberg v2.");
            }
        }
    }

    private static String columnType(Statement statement, UUID id, String name) throws SQLException {
        try (var rows = statement.executeQuery("SHOW COLUMNS FROM " + table(id))) {
            while (rows.next()) if (rows.getString(1).equals(name)) return rows.getString(2);
            return null;
        }
    }

    private static long elapsed(long start) { return (System.nanoTime() - start) / 1_000_000; }
}
