package dev.finedata.catalog.internal;

import static dev.finedata.catalog.internal.CatalogStore.fail;

import io.trino.jdbc.QueryStats;
import io.trino.jdbc.TrinoStatement;
import jakarta.validation.constraints.*;
import java.sql.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicReference;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.statement.select.Select;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

@Service
class Queries {
    record Request(@NotBlank @Size(max=16000) String sql, @Min(1) @Max(500) Integer maxRows,
                   @Min(1) @Max(30) Integer timeoutSeconds) {}
    record Query(UUID id, String sql, String state, Instant createdAt, Long durationMs, String trinoQueryId,
                 Integer rowCount, String error) {}
    record Column(String name, String type) {}
    record Results(List<Column> columns, List<List<String>> rows, boolean truncated,
                   Long processedRows, Long processedBytes, Long cpuMs, Long elapsedTimeMs, Long physicalInputBytes) {}
    record History(List<Query> items, int page, int size, long total) {}

    private final TrinoAccess trino;
    private final JdbcClient db;
    private final JsonMapper json;
    private final ThreadPoolTaskExecutor pool;
    private final Semaphore slots = new Semaphore(2);

    Queries(TrinoAccess trino, JdbcClient db, JsonMapper json, @Qualifier("sqlExecutor") ThreadPoolTaskExecutor pool) {
        this.trino = trino;
        this.db = db;
        this.json = json;
        this.pool = pool;
    }

    @EventListener(ApplicationReadyEvent.class)
    void recover() {
        db.sql("""
                UPDATE explorer_query SET state='FAILED',error='Requête interrompue par le redémarrage.'
                WHERE state='RUNNING'
                """).update();
    }

    static void validateSql(String sql) {
        try {
            var statements = CCJSqlParserUtil.parseStatements(IcebergTimeTravelSql.forValidation(sql));
            if (statements.size() == 1 && statements.getFirst() instanceof Select) return;
        } catch (net.sf.jsqlparser.JSQLParserException ignored) {
            // Parser errors can contain the submitted SQL.
        }
        throw fail(HttpStatus.UNPROCESSABLE_ENTITY, "READ_ONLY_SQL", "Une seule requête SELECT ou WITH … SELECT est autorisée.");
    }

    Query submit(Request request) {
        if (!slots.tryAcquire()) throw fail(HttpStatus.TOO_MANY_REQUESTS, "SQL_BUSY", "Deux requêtes sont déjà en cours.");
        UUID id = UUID.randomUUID();
        try {
            validateSql(request.sql());
            db.sql("INSERT INTO explorer_query (id,sql_text,state) VALUES (:id,:sql,'RUNNING')")
                    .param("id", id).param("sql", request.sql()).update();
            try {
                pool.execute(() -> perform(id, request));
            } catch (RuntimeException error) {
                finish(id, System.nanoTime(), null, null, "Exécuteur SQL indisponible.");
                throw error;
            }
        } catch (RuntimeException error) {
            slots.release();
            throw error;
        }
        return query(id);
    }

    private void perform(UUID id, Request request) {
        long start = System.nanoTime();
        var stats = new AtomicReference<QueryStats>();
        try {
            try (var connection = trino.query(); var statement = connection.createStatement()) {
                statement.setQueryTimeout(request.timeoutSeconds() == null ? 15 : request.timeoutSeconds());
                int limit = request.maxRows() == null ? 100 : request.maxRows();
                statement.setMaxRows(limit + 1);
                statement.unwrap(TrinoStatement.class).setProgressMonitor(stats::set);
                try (var rows = statement.executeQuery(request.sql())) {
                    var result = collect(rows, limit, stats);
                    finish(id, start, stats.get(), result, null);
                }
            }
        } catch (SQLException error) {
            var code = error.getSQLState();
            var detail = Objects.toString(error.getMessage(), "").toLowerCase(Locale.ROOT);
            String message = detail.contains("time limit") || detail.contains("maximum time")
                    || detail.contains("time exceeded") || error instanceof SQLTimeoutException
                    ? "Délai d’exécution SQL dépassé."
                    : detail.contains("access denied") || detail.contains("cannot access")
                    ? "Accès refusé à ce catalogue, schéma ou objet."
                    : "Trino n’a pas pu exécuter la requête. Vérifiez la syntaxe et les tables publiées.";
            finish(id, start, stats.get(), null, message + (code == null ? "" : " (SQLSTATE " + code + ")"));
        } catch (RuntimeException error) {
            finish(id, start, stats.get(), null, "Le résultat SQL n’a pas pu être traité.");
        } finally {
            slots.release();
        }
    }

    private Results collect(ResultSet rows, int limit, AtomicReference<QueryStats> stats) throws SQLException {
        var meta = rows.getMetaData();
        int n = meta.getColumnCount();
        if (n > 128) throw fail(HttpStatus.UNPROCESSABLE_ENTITY, "SQL_COLUMN_LIMIT", "Le résultat dépasse 128 colonnes.");
        var columns = new ArrayList<Column>();
        for (int i=1; i<=n; i++) columns.add(new Column(meta.getColumnLabel(i), meta.getColumnTypeName(i)));
        var output = new ArrayList<List<String>>();
        boolean truncated = false;
        long units = 0;
        while (rows.next()) {
            if (output.size() == limit) { truncated = true; break; }
            var row = new ArrayList<String>();
            for (int i=1; i<=n; i++) {
                var value = rows.getString(i);
                if (value != null) units += value.length();
                row.add(value);
            }
            if (units > 128 * 1024) { truncated = true; break; }
            output.add(row);
        }
        var finalStats = stats.get();
        return new Results(columns, output, truncated, finalStats == null ? null : finalStats.getProcessedRows(),
                finalStats == null ? null : finalStats.getProcessedBytes(), finalStats == null ? null : finalStats.getCpuTimeMillis(),
                finalStats == null ? null : finalStats.getElapsedTimeMillis(), finalStats == null ? null : finalStats.getPhysicalInputBytes());
    }

    private void finish(UUID id, long start, QueryStats stats, Results result, String error) {
        db.sql("""
                UPDATE explorer_query SET state=:state, duration_ms=:duration, trino_query_id=:trino,
                    row_count=:count, error=:error, result=CAST(:result AS jsonb)
                WHERE id=:id AND state='RUNNING'
                """).param("id", id).param("state", error == null ? "COMPLETED" : "FAILED")
                .param("duration", (System.nanoTime()-start)/1_000_000)
                .param("trino", stats == null ? null : stats.getQueryId())
                .param("count", result == null ? null : result.rows().size()).param("error", error)
                .param("result", result == null ? null : json.writeValueAsString(result)).update();
    }

    Query query(UUID id) {
        return db.sql("SELECT * FROM explorer_query WHERE id=:id").param("id", id).query(this::map)
                .optional().orElseThrow(() -> fail(HttpStatus.NOT_FOUND, "QUERY_NOT_FOUND", "Requête introuvable."));
    }

    Results results(UUID id) {
        var query = query(id);
        if (!query.state().equals("COMPLETED")) throw fail(HttpStatus.CONFLICT, "QUERY_INCOMPLETE", "Aucun résultat disponible.");
        return db.sql("SELECT result::text FROM explorer_query WHERE id=:id").param("id", id)
                .query(String.class).optional().map(value -> json.readValue(value, Results.class)).orElseThrow();
    }

    History history(int page, int size) {
        var items = db.sql("SELECT * FROM explorer_query ORDER BY created_at DESC,id LIMIT :size OFFSET :offset")
                .param("size", size).param("offset", (long) page*size).query(this::map).list();
        return new History(items, page, size, db.sql("SELECT count(*) FROM explorer_query").query(Long.class).single());
    }

    private Query map(ResultSet row, int index) throws SQLException {
        return new Query(row.getObject("id", UUID.class), row.getString("sql_text"), row.getString("state"),
                row.getTimestamp("created_at").toInstant(), row.getObject("duration_ms", Long.class),
                row.getString("trino_query_id"), row.getObject("row_count", Integer.class), row.getString("error"));
    }
}
