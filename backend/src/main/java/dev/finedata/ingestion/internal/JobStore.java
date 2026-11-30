package dev.finedata.ingestion.internal;

import static dev.finedata.ingestion.internal.Ingestion.*;

import dev.finedata.web.ApiFailure;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

@Repository
class JobStore {
    private static final Metrics EMPTY = new Metrics(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0);
    private final JdbcClient jdbc;
    private final JsonMapper json;

    JobStore(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    Job submit(Request request, String key) {
        String body = json.writeValueAsString(request);
        String hash = digest(body);
        var id = UUID.randomUUID();
        var inserted = jdbc.sql("""
                INSERT INTO ingestion_job (id, idempotency_key, request_hash, request, status, stage, metrics)
                VALUES (:id, :key, :hash, CAST(:request AS jsonb), 'PENDING', 'PENDING', CAST(:metrics AS jsonb))
                ON CONFLICT (idempotency_key) DO NOTHING
                RETURNING id
                """).param("id", id).param("key", key).param("hash", hash)
                .param("request", body).param("metrics", json.writeValueAsString(EMPTY)).query(UUID.class).optional();
        if (inserted.isPresent()) return job(id);
        return jdbc.sql("SELECT * FROM ingestion_job WHERE idempotency_key = :key").param("key", key)
                .query((row, index) -> {
                    if (!hash.equals(row.getString("request_hash"))) {
                        throw new ApiFailure(HttpStatus.CONFLICT, "IDEMPOTENCY_MISMATCH", "Cette clé désigne une autre configuration.");
                    }
                    return map(row, index);
                }).single();
    }

    UUID claim() {
        return jdbc.sql("""
                UPDATE ingestion_job SET status = 'RUNNING', stage = 'EXTRACTING', started_at = clock_timestamp()
                WHERE id = (
                    SELECT id FROM ingestion_job WHERE status = 'PENDING'
                    ORDER BY created_at, id LIMIT 1 FOR UPDATE SKIP LOCKED
                ) RETURNING id
                """).query(UUID.class).optional().orElse(null);
    }

    void recoverInterrupted() {
        jdbc.sql("""
                UPDATE ingestion_job SET status = 'FAILED', stage = 'FAILED', finished_at = clock_timestamp(),
                    error = 'Exécution interrompue par le redémarrage de FineData.'
                WHERE status = 'RUNNING'
                """).update();
    }

    void progress(UUID id, Stage stage, String schema, String table, Metrics metrics) {
        jdbc.sql("""
                UPDATE ingestion_job SET stage = :stage, schema_name = :schema, table_name = :table, metrics = CAST(:metrics AS jsonb)
                WHERE id = :id AND status = 'RUNNING'
                """).param("stage", stage.name()).param("schema", schema).param("table", table)
                .param("metrics", json.writeValueAsString(metrics)).param("id", id).update();
    }

    void stageResult(UUID id, Result result) {
        jdbc.sql("""
                UPDATE ingestion_job SET staged_result = CAST(:result AS jsonb), metrics = CAST(:metrics AS jsonb)
                WHERE id = :id AND status = 'RUNNING'
                """).param("id", id).param("metrics", json.writeValueAsString(result.metrics()))
                .param("result", json.writeValueAsString(result)).update();
    }

    void complete(UUID id) {
        if (jdbc.sql("""
                UPDATE ingestion_job SET status = 'COMPLETED', stage = 'COMPLETED', finished_at = clock_timestamp(),
                    result = staged_result, staged_result = NULL
                WHERE id = :id AND status = 'RUNNING' AND staged_result IS NOT NULL
                """).param("id", id).update() != 1) {
            throw new IllegalStateException("Publication concurrente ou interrompue.");
        }
    }

    void fail(UUID id, String error) {
        jdbc.sql("""
                UPDATE ingestion_job SET status = 'FAILED', stage = 'FAILED', finished_at = clock_timestamp(),
                    metrics = jsonb_set(metrics, '{duration_ms}',
                       to_jsonb(greatest(0, (extract(epoch from (clock_timestamp() - started_at)) * 1000)::bigint))),
                    error = :error
                WHERE id = :id AND status = 'RUNNING'
                """).param("id", id).param("error", error).update();
    }

    Job job(UUID id) {
        return jdbc.sql("SELECT * FROM ingestion_job WHERE id = :id").param("id", id)
                .query(this::map).optional().orElseThrow(() -> missing());
    }

    Result result(UUID id) {
        return jdbc.sql("SELECT result FROM ingestion_job WHERE id = :id").param("id", id)
                .query((row, index) -> {
                    String value = row.getString(1);
                    if (value == null) {
                        throw new ApiFailure(HttpStatus.CONFLICT, "RESULT_UNAVAILABLE", "Aucun résultat validé pour ce job.");
                    }
                    return json.readValue(value, Result.class);
                }).optional().orElseThrow(() -> missing());
    }

    Page jobs(int page, int size, Status status, UUID source, Format format, String search) {
        var where = """
                FROM ingestion_job WHERE (CAST(:status AS text) IS NULL OR status = :status)
                AND (CAST(:source AS text) IS NULL OR request->>'source_id' = :source)
                AND (CAST(:format AS text) IS NULL OR request->>'format' = :format)
                AND (strpos(lower(request->>'destination'), lower(:search)) > 0
                    OR strpos(lower(coalesce(table_name, '')), lower(:search)) > 0)
                """;
        var items = filter("SELECT * " + where + " ORDER BY created_at DESC, id DESC LIMIT :limit OFFSET :offset",
                status, source, format, search).param("limit", size).param("offset", (long) page * size).query(this::map).list();
        long count = filter("SELECT count(*) " + where, status, source, format, search).query(Long.class).single();
        return new Page(items, page, size, count);
    }

    private JdbcClient.StatementSpec filter(String sql, Status status, UUID source, Format format, String search) {
        return jdbc.sql(sql).param("status", status == null ? null : status.name())
                .param("source", source == null ? null : source.toString())
                .param("format", format == null ? null : format.name()).param("search", search);
    }

    private Job map(ResultSet row, int ignored) throws SQLException {
        return new Job(row.getObject("id", UUID.class), Status.valueOf(row.getString("status")),
                Stage.valueOf(row.getString("stage")), json.readValue(row.getString("request"), Request.class),
                row.getString("schema_name"), row.getString("table_name"),
                instant(row, "created_at"), instant(row, "started_at"), instant(row, "finished_at"),
                json.readValue(row.getString("metrics"), Metrics.class), row.getString("error"));
    }

    private static Instant instant(ResultSet row, String field) throws SQLException {
        var stamp = row.getTimestamp(field);
        return stamp == null ? null : stamp.toInstant();
    }

    private static ApiFailure missing() {
        return new ApiFailure(HttpStatus.NOT_FOUND, "JOB_NOT_FOUND", "Ce job d’ingestion n’existe pas.");
    }

    private static String digest(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException(error);
        }
    }
}
