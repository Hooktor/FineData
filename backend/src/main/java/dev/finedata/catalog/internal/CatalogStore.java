package dev.finedata.catalog.internal;

import static dev.finedata.catalog.internal.CatalogData.*;

import dev.finedata.web.ApiFailure;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.core.type.TypeReference;

@Repository
class CatalogStore {
    private static final String BASE = """
            FROM catalog_dataset c JOIN ingestion_job j ON j.id=c.id
            LEFT JOIN source_connection s ON s.id=(j.request->>'source_id')::uuid
            """;
    private static final String FIELDS = """
            SELECT c.*, j.result, j.request, j.schema_name, j.table_name, s.name AS source_name
            """;
    private final JdbcClient sql;
    private final JsonMapper json;

    CatalogStore(JdbcClient sql, JsonMapper json) {
        this.sql = sql;
        this.json = json;
    }

    Run run(UUID id) {
        return sql.sql(FIELDS + BASE + " WHERE c.id=:id").param("id", id).query(this::map).optional()
                .orElseThrow(() -> fail(HttpStatus.NOT_FOUND, "DATASET_NOT_FOUND", "Dataset introuvable."));
    }

    Listing<Dataset> list(int page, int size, String search, String format, boolean publishedOnly) {
        String where = """
                 WHERE (NOT :published OR c.state='PUBLISHED')
                 AND (strpos(lower(j.request->>'destination'), lower(:q)) > 0
                      OR strpos(lower(j.table_name), lower(:q)) > 0)
                 AND (:format='' OR j.request->>'format'=:format)
                """;
        var rows = filter(FIELDS + BASE + where + " ORDER BY c.created_at DESC,c.id LIMIT :limit OFFSET :offset",
                search, format, publishedOnly).param("limit", size).param("offset", (long) page*size)
                .query(this::map).list().stream().map(Run::dataset).toList();
        long total = filter("SELECT count(*) " + BASE + where, search, format, publishedOnly).query(Long.class).single();
        return new Listing<>(rows, page, size, total);
    }

    private JdbcClient.StatementSpec filter(String query, String search, String format, boolean publishedOnly) {
        return sql.sql(query).param("q", search).param("format", format).param("published", publishedOnly);
    }

    Dataset enqueue(UUID id) {
        boolean ready = sql.sql("SELECT EXISTS(SELECT FROM ingestion_job WHERE id=:id AND status='COMPLETED')")
                .param("id", id).query(Boolean.class).single();
        if (!ready) throw fail(HttpStatus.CONFLICT, "INGESTION_NOT_COMPLETED", "Le résultat d’ingestion validé est requis.");
        sql.sql("""
                INSERT INTO catalog_dataset(id,state) VALUES (:id,'PENDING')
                ON CONFLICT (id) DO UPDATE SET state='PENDING', error=NULL
                WHERE catalog_dataset.state='FAILED'
                """).param("id", id).update();
        return run(id).dataset();
    }

    UUID claim() {
        return sql.sql("""
                UPDATE catalog_dataset SET state='PUBLISHING' WHERE id=(
                    SELECT id FROM catalog_dataset WHERE state='PENDING'
                    ORDER BY created_at,id LIMIT 1 FOR UPDATE SKIP LOCKED
                ) RETURNING id
                """).query(UUID.class).optional().orElse(null);
    }

    void recover() {
        sql.sql("UPDATE catalog_dataset SET state='PENDING' WHERE state='PUBLISHING'").update();
    }

    tools.jackson.databind.JsonNode benchmarkMetrics(UUID id) {
        return sql.sql("SELECT benchmark_metrics::text FROM catalog_dataset WHERE id=:id").param("id", id)
                .query((row, index) -> {
                    var value = row.getString(1);
                    return value == null ? json.nullNode() : json.readTree(value);
                }).single();
    }

    void complete(UUID id, String location, Object metrics) {
        sql.sql("""
                UPDATE catalog_dataset SET state='PUBLISHED',sql_location=:location,published_at=clock_timestamp(),
                    benchmark_metrics=CAST(:metrics AS jsonb),error=NULL
                WHERE id=:id AND state='PUBLISHING'
                """).param("id", id).param("location", location).param("metrics", json.writeValueAsString(metrics)).update();
    }

    void location(UUID id, String location) {
        sql.sql("UPDATE catalog_dataset SET sql_location=:location WHERE id=:id AND state='PUBLISHING'")
                .param("id", id).param("location", location).update();
    }

    void failed(UUID id, String message) {
        sql.sql("UPDATE catalog_dataset SET state='FAILED',error=:message WHERE id=:id AND state='PUBLISHING'")
                .param("id", id).param("message", message).update();
    }

    private Run map(ResultSet row, int ignored) throws SQLException {
        var id = row.getObject("id", UUID.class);
        var result = json.readTree(row.getString("result"));
        var request = json.readTree(row.getString("request"));
        var metrics = result.path("metrics");
        var fields = json.convertValue(result.path("fields"), new TypeReference<java.util.List<Field>>() {});
        var files = json.convertValue(result.path("files"), new TypeReference<java.util.List<File>>() {});
        var checks = json.convertValue(result.path("checks"), new TypeReference<java.util.List<Check>>() {});
        var selections = json.convertValue(request.path("columns"), new TypeReference<java.util.List<Selection>>() {});
        var partitions = json.convertValue(request.path("partition_by"), new TypeReference<java.util.List<String>>() {});
        var dataset = new Dataset(id, request.path("destination").asText(),
                UUID.fromString(request.path("source_id").asText()), row.getString("source_name"), row.getString("schema_name"),
                row.getString("table_name"), CATALOG, SCHEMA, table(id), request.path("format").asText(),
                request.path("compression").asText(), metrics.path("rows_written").asLong(), fields.size(),
                metrics.path("bytes").asLong(), files.size(), metrics.path("partitions").asInt(),
                result.path("data_uri").asText(), result.path("manifest_uri").asText(), row.getString("sql_location"),
                instant(row, "created_at"), instant(row, "published_at"), row.getString("state"), row.getString("error"),
                fields, checks, selections);
        return new Run(dataset, files, partitions);
    }

    private Instant instant(ResultSet row, String column) throws SQLException {
        var timestamp = row.getTimestamp(column);
        return timestamp == null ? null : timestamp.toInstant();
    }

    static ApiFailure fail(HttpStatus status, String code, String message) {
        return new ApiFailure(status, code, message);
    }
}
