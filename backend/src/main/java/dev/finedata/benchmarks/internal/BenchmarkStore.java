package dev.finedata.benchmarks.internal;

import static dev.finedata.benchmarks.internal.Benchmark.*;

import dev.finedata.web.ApiFailure;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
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
class BenchmarkStore {
    private final JdbcClient db;
    private final JsonMapper json;

    BenchmarkStore(JdbcClient db, JsonMapper json) {
        this.db = db;
        this.json = json;
    }

    Campaign create(Request request, JsonNode environment) {
        UUID id = UUID.randomUUID();
        db.sql("""
                INSERT INTO benchmark_campaign(id,request,environment,state)
                VALUES (:id,CAST(:request AS jsonb),CAST(:environment AS jsonb),'DRAFT')
                """).param("id", id).param("request", json.writeValueAsString(request))
                .param("environment", json.writeValueAsString(environment)).update();
        return get(id);
    }

    Campaign get(UUID id) {
        return db.sql("SELECT * FROM benchmark_campaign WHERE id=:id").param("id", id).query(this::map).optional()
                .orElseThrow(() -> new ApiFailure(HttpStatus.NOT_FOUND, "BENCHMARK_NOT_FOUND", "Campagne introuvable."));
    }

    Page list(int page, int size) {
        var items = db.sql("SELECT * FROM benchmark_campaign ORDER BY created_at DESC,id LIMIT :size OFFSET :offset")
                .param("size", size).param("offset", (long) page * size).query(this::map).list();
        return new Page(items, page, size, db.sql("SELECT count(*) FROM benchmark_campaign").query(Long.class).single());
    }

    Campaign launch(UUID id) {
        try {
            int queued = db.sql("UPDATE benchmark_campaign SET state='PENDING' WHERE id=:id AND state='DRAFT'")
                    .param("id", id).update();
            var campaign = get(id);
            if (queued == 0 && !List.of("PENDING","RUNNING").contains(campaign.state())) {
                throw conflict("Cette campagne a déjà été exécutée. Créez une nouvelle campagne pour la répéter.");
            }
            return campaign;
        } catch (DuplicateKeyException active) {
            throw conflict("Une autre campagne est déjà en attente ou en cours.");
        }
    }

    UUID claim() {
        return db.sql("""
                UPDATE benchmark_campaign SET state='RUNNING', started_at=clock_timestamp()
                WHERE id=(SELECT id FROM benchmark_campaign WHERE state='PENDING'
                 ORDER BY created_at,id LIMIT 1 FOR UPDATE SKIP LOCKED) RETURNING id
                """).query(UUID.class).optional().orElse(null);
    }

    @Transactional
    public void recover() {
        db.sql("""
                UPDATE benchmark_run SET state='FAILED',error='Exécution interrompue par un redémarrage.'
                WHERE state='RUNNING'
                """).update();
        db.sql("""
                UPDATE benchmark_campaign SET state='FAILED',finished_at=clock_timestamp(),
                    error='Campagne interrompue par un redémarrage. Les mesures déjà enregistrées sont conservées.'
                WHERE state='RUNNING'
                """).update();
    }

    void startRun(UUID id, int ordinal, int scenario, int repetition, boolean warmup) {
        db.sql("""
                INSERT INTO benchmark_run(campaign_id,ordinal,scenario_index,repetition,warmup,state)
                VALUES (:id,:ordinal,:scenario,:repetition,:warmup,'RUNNING')
                """).param("id", id).param("ordinal", ordinal).param("scenario", scenario)
                .param("repetition", repetition).param("warmup", warmup).update();
    }

    void checkpoint(UUID id, int ordinal, UUID job, JsonNode result) {
        db.sql("""
                UPDATE benchmark_run SET job_id=:job,result=CAST(:result AS jsonb)
                WHERE campaign_id=:id AND ordinal=:ordinal AND state='RUNNING'
                """).param("id", id).param("ordinal", ordinal).param("job", job)
                .param("result", json.writeValueAsString(result)).update();
    }

    @Transactional
    public void finishRun(UUID id, int ordinal, String error) {
        db.sql("""
                UPDATE benchmark_run SET state=:state,error=:error WHERE campaign_id=:id AND ordinal=:ordinal
                """).param("id", id).param("ordinal", ordinal)
                .param("state", error == null ? "COMPLETED" : "FAILED").param("error", error).update();
        if (error == null) {
            db.sql("UPDATE benchmark_campaign SET completed_runs=completed_runs+1 WHERE id=:id").param("id", id).update();
        }
    }

    void finish(UUID id, String error) {
        db.sql("""
                UPDATE benchmark_campaign SET state=:state,error=:error,finished_at=clock_timestamp() WHERE id=:id
                """).param("id", id).param("error", error)
                .param("state", error == null ? "COMPLETED" : "FAILED").update();
    }

    List<Run> runs(UUID id) {
        get(id);
        return db.sql("SELECT * FROM benchmark_run WHERE campaign_id=:id ORDER BY ordinal").param("id", id)
                .query((row, index) -> new Run(row.getInt("ordinal"), row.getInt("scenario_index"),
                        row.getInt("repetition"), row.getBoolean("warmup"), row.getObject("job_id", UUID.class),
                        row.getString("state"), node(row.getString("result")), row.getString("error"))).list();
    }

    Dashboard dashboard() {
        var recent = db.sql("""
                SELECT id,kind,name,state,at FROM (
                    SELECT id,'JOB' AS kind,request->>'destination' AS name,status AS state,created_at AS at FROM ingestion_job
                    UNION ALL
                    SELECT id,'BENCHMARK',request->>'name',state,created_at FROM benchmark_campaign
                ) activity ORDER BY at DESC,id LIMIT 8
                """).query((row, index) -> new Activity(row.getObject("id", UUID.class), row.getString("kind"),
                row.getString("name"), row.getString("state"), time(row, "at"))).list();
        return db.sql("""
                SELECT (SELECT count(*) FROM source_connection) AS sources,
                       (SELECT count(*) FROM catalog_dataset WHERE state='PUBLISHED') AS datasets,
                       (SELECT count(*) FROM ingestion_job WHERE status='COMPLETED') AS successful,
                       (SELECT count(*) FROM ingestion_job WHERE status='FAILED') AS failed,
                       (SELECT COALESCE(sum((result->'metrics'->>'bytes')::bigint),0)
                        FROM ingestion_job WHERE status='COMPLETED') AS bytes,
                       (SELECT count(*) FROM benchmark_campaign) AS campaigns
                """).query((row, index) -> new Dashboard(row.getLong("sources"), row.getLong("datasets"),
                        row.getLong("successful"), row.getLong("failed"), row.getLong("bytes"),
                        row.getLong("campaigns"), recent)).single();
    }

    private Campaign map(ResultSet row, int index) throws SQLException {
        var request = json.readValue(row.getString("request"), Request.class);
        return new Campaign(row.getObject("id", UUID.class), request, node(row.getString("environment")),
                row.getString("state"), row.getInt("completed_runs"), request.expected(),
                time(row, "created_at"), time(row, "started_at"), time(row, "finished_at"), row.getString("error"));
    }

    private JsonNode node(String value) { return value == null ? null : json.readTree(value); }

    private static Instant time(ResultSet row, String column) throws SQLException {
        var value = row.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }

    private static ApiFailure conflict(String message) {
        return new ApiFailure(HttpStatus.CONFLICT, "BENCHMARK_CONFLICT", message);
    }
}
