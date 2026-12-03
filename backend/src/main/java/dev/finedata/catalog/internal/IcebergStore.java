package dev.finedata.catalog.internal;

import static dev.finedata.catalog.internal.IcebergData.*;
import static dev.finedata.catalog.internal.CatalogStore.fail;

import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Repository
class IcebergStore {
    private final JdbcClient db;
    private final JsonMapper json;

    IcebergStore(JdbcClient db, JsonMapper json) {
        this.db = db;
        this.json = json;
    }

    @Transactional
    public Operation create(Create input, String key) {
        var id = identity(null, Kind.CREATE, key);
        db.sql("""
                INSERT INTO iceberg_table(id,name,partition_spec)
                VALUES (:id,:name,CAST(:partition AS jsonb))
                ON CONFLICT (id) DO NOTHING
                """).param("id", id).param("name", input.name())
                .param("partition", json.writeValueAsString(input.partition())).update();
        return enqueue(id, id, Kind.CREATE, json.valueToTree(input), input.jobId());
    }

    Operation submit(UUID table, Kind kind, Object input, UUID job, String key) {
        table(table, true);
        return enqueue(identity(table, kind, key), table, kind, json.valueToTree(input), job);
    }

    private Operation enqueue(UUID id, UUID table, Kind kind, JsonNode input, UUID job) {
        try {
            db.sql("""
                    INSERT INTO iceberg_operation(id,table_id,kind,payload,job_id)
                    VALUES (:id,:table,:kind,CAST(:payload AS jsonb),:job)
                    ON CONFLICT (id) DO NOTHING
                    """).param("id", id).param("table", table).param("kind", kind.name())
                    .param("payload", json.writeValueAsString(input)).param("job", job).update();
        } catch (DuplicateKeyException error) {
            throw fail(HttpStatus.CONFLICT, "ICEBERG_WRITE_CONFLICT",
                    "Une opération est déjà active ou ce lot a déjà été soumis pour la table.");
        }
        var saved = task(id);
        if (!saved.payload().equals(input)) {
            throw fail(HttpStatus.CONFLICT, "ICEBERG_IDEMPOTENCY_MISMATCH", "Cette clé désigne une demande différente.");
        }
        return saved.operation();
    }

    UUID claim() {
        return db.sql("""
                UPDATE iceberg_operation SET state='RUNNING' WHERE id=(
                    SELECT id FROM iceberg_operation WHERE state='PENDING'
                    ORDER BY created_at,id LIMIT 1 FOR UPDATE SKIP LOCKED
                ) RETURNING id
                """).query(UUID.class).optional().orElse(null);
    }

    void recover() {
        db.sql("""
                UPDATE iceberg_operation SET state=CASE WHEN attempted THEN 'UNCERTAIN' ELSE 'PENDING' END,
                    error=CASE WHEN attempted THEN 'Redémarrage pendant une écriture Iceberg. Vérification requise.' END
                WHERE state='RUNNING'
                """).update();
    }

    List<UUID> uncertain() {
        return db.sql("SELECT id FROM iceberg_operation WHERE state='UNCERTAIN' ORDER BY created_at")
                .query(UUID.class).list();
    }

    void job(UUID id, UUID job, Long stagingMs) {
        db.sql("UPDATE iceberg_operation SET job_id=:job,staging_ms=:ms WHERE id=:id")
                .param("id", id).param("job", job).param("ms", stagingMs).update();
    }

    void attempt(UUID id, Long baseline) {
        int changed = db.sql("""
                UPDATE iceberg_operation SET attempted=true,baseline_snapshot=:baseline
                WHERE id=:id AND state='RUNNING' AND NOT attempted
                """).param("id", id).param("baseline", baseline).update();
        if (changed != 1) throw new IllegalStateException("Iceberg operation may already have started");
    }

    void written(UUID id, long writeMs) {
        db.sql("UPDATE iceberg_operation SET write_ms=:ms WHERE id=:id")
                .param("id", id).param("ms", writeMs).update();
    }

    @Transactional
    public void complete(Task task, long snapshot, long verificationMs) {
        var operation = task.operation();
        if (operation.kind() == Kind.CREATE) {
            db.sql("""
                    UPDATE iceberg_table SET source_job=:job,published_at=COALESCE(published_at,clock_timestamp())
                    WHERE id=:table
                    """).param("job", operation.jobId()).param("table", operation.tableId()).update();
        }
        db.sql("""
                UPDATE iceberg_operation SET state='COMPLETED',error=NULL,snapshot_id=:snapshot,verification_ms=:ms
                WHERE id=:id AND state IN ('RUNNING','UNCERTAIN')
                """).param("id", operation.id()).param("snapshot", snapshot).param("ms", verificationMs).update();
    }

    void failed(UUID id, boolean uncertain, String error) {
        db.sql("UPDATE iceberg_operation SET state=:state,error=:error WHERE id=:id AND state='RUNNING'")
                .param("id", id).param("state", uncertain ? "UNCERTAIN" : "FAILED").param("error", error).update();
    }

    Task task(UUID id) {
        return db.sql("SELECT * FROM iceberg_operation WHERE id=:id").param("id", id).query((row, index) -> {
            var snapshot = row.getObject("snapshot_id", Long.class);
            var op = new Operation(id, row.getObject("table_id", UUID.class), Kind.valueOf(row.getString("kind")),
                    row.getObject("job_id", UUID.class), row.getString("state"),
                    snapshot == null ? null : snapshot.toString(), row.getObject("staging_ms", Long.class),
                    row.getObject("write_ms", Long.class), row.getObject("verification_ms", Long.class),
                    row.getString("error"));
            return new Task(op, json.readTree(row.getString("payload")), row.getBoolean("attempted"),
                    row.getObject("baseline_snapshot", Long.class));
        }).optional().orElseThrow(() -> missing("Opération Iceberg introuvable."));
    }

    Table table(UUID id, boolean published) {
        return db.sql("SELECT * FROM iceberg_table WHERE id=:id AND (NOT :published OR published_at IS NOT NULL)")
                .param("id", id).param("published", published).query(this::map)
                .optional().orElseThrow(() -> missing("Table Iceberg introuvable ou non publiée."));
    }

    List<Table> list() {
        return db.sql("SELECT * FROM iceberg_table WHERE published_at IS NOT NULL ORDER BY published_at DESC,id LIMIT 100")
                .query(this::map).list();
    }

    private Table map(ResultSet row, int index) throws SQLException {
        var partition = row.getString("partition_spec");
        var at = row.getTimestamp("published_at");
        return new Table(row.getObject("id", UUID.class), row.getString("name"),
                partition == null ? null : json.readValue(partition, Partition.class),
                row.getObject("source_job", UUID.class), at == null ? null : at.toInstant());
    }

    private static UUID identity(UUID table, Kind kind, String key) {
        return UUID.nameUUIDFromBytes(("finedata-iceberg-v1:" + kind + ":" + table + ":" + key)
                .getBytes(StandardCharsets.UTF_8));
    }

    private static RuntimeException missing(String message) {
        return fail(HttpStatus.NOT_FOUND, "ICEBERG_NOT_FOUND", message);
    }
}
