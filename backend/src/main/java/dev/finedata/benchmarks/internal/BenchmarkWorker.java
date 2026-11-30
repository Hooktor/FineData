package dev.finedata.benchmarks.internal;

import static dev.finedata.benchmarks.internal.Benchmark.*;

import dev.finedata.catalog.BenchmarkCatalog;
import dev.finedata.ingestion.BenchmarkIngestion;
import dev.finedata.web.ApiFailure;
import java.time.Duration;
import java.util.*;
import java.util.function.Supplier;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

@Service
class BenchmarkWorker {
    private static final System.Logger LOG = System.getLogger(BenchmarkWorker.class.getName());
    private final BenchmarkStore store;
    private final BenchmarkIngestion ingestion;
    private final BenchmarkCatalog catalog;
    private final JsonMapper json;
    private volatile boolean ready;

    BenchmarkWorker(BenchmarkStore store, BenchmarkIngestion ingestion, BenchmarkCatalog catalog, JsonMapper json) {
        this.store = store;
        this.ingestion = ingestion;
        this.catalog = catalog;
        this.json = json;
    }

    @EventListener(ApplicationReadyEvent.class)
    void recover() { store.recover(); ready = true; }

    @Scheduled(fixedDelay=700, scheduler="benchmarkScheduler")
    void poll() {
        if (!ready) return;
        UUID id = store.claim();
        if (id == null) return;
        String error = null;
        try {
            execute(store.get(id));
        } catch (InterruptedException interrupted) {
            error = "Campagne interrompue. Les mesures disponibles ont été conservées.";
            Thread.currentThread().interrupt();
        } catch (RuntimeException failure) {
            error = safeMessage(failure);
            LOG.log(System.Logger.Level.WARNING, "Benchmark {0} failed ({1})", id, failure.getClass().getSimpleName());
        }
        store.finish(id, error);
    }

    private record Reference(String table, JsonNode fields, long count, Map<Query, JsonNode> answers) {}

    private void execute(Campaign campaign) throws InterruptedException {
        var request = campaign.request();
        Reference reference = null;
        int ordinal = 0;
        for (int round = 0; round < request.warmup() + request.repetitions(); round++) {
            boolean warmup = round < request.warmup();
            int repetition = 1 + (warmup ? round : round - request.warmup());
            for (int step = 0; step < request.scenarios().size(); step++) {
                int index = (round + step) % request.scenarios().size();
                store.startRun(campaign.id(), ++ordinal, index, repetition, warmup);
                try {
                    reference = run(campaign, ordinal, request.scenarios().get(index), reference);
                    store.finishRun(campaign.id(), ordinal, null);
                } catch (InterruptedException | RuntimeException failure) {
                    store.finishRun(campaign.id(), ordinal, safeMessage(failure));
                    throw failure;
                }
            }
        }
    }

    private Reference run(Campaign campaign, int ordinal, Scenario scenario, Reference reference) throws InterruptedException {
        var id = campaign.id();
        var request = campaign.request();
        var config = json.createObjectNode();
        config.put("source_id", request.sourceId().toString())
                .put("table_id", request.tableId()).put("format", scenario.format().name())
                .put("compression", scenario.compression().name()).put("batch_size", scenario.batchSize())
                .put("fetch_size", request.fetchSize()).put("destination", "bench-" + id + "-" + ordinal);
        config.set("columns", json.valueToTree(request.columns()));
        config.set("partition_by", json.valueToTree(scenario.partitionBy()));
        var job = ingestion.enqueue(config, "bench:" + id + ":" + ordinal);
        var raw = json.createObjectNode();
        store.checkpoint(id, ordinal, job, raw);
        await(() -> ingestion.job(job), "status", "COMPLETED", "Ingestion");
        var result = ingestion.result(job);
        raw.set("ingestion", result);
        long rows = result.path("metrics").path("rows_written").asLong();
        if (rows <= 0) throw invalid("Le benchmark SQL exige au moins une ligne à contrôler.");
        store.checkpoint(id, ordinal, job, raw);

        catalog.enqueue(job);
        await(() -> catalog.publication(job).orElseThrow().dataset(), "state", "PUBLISHED", "Publication");
        var published = catalog.publication(job).orElseThrow();
        var dataset = published.dataset();
        var fields = dataset.path("fields");
        var table = BenchmarkSql.table(dataset);
        raw.set("dataset", dataset);
        raw.set("publication", published.metrics());
        var storage = raw.putObject("storage");
        long originalBytes = dataset.path("bytes").asLong();
        storage.put("original_bytes", originalBytes);
        var derived = published.metrics().path("derived_bytes");
        storage.set("derived_bytes", derived.isMissingNode() ? json.nullNode() : derived);
        if (derived.isNumber()) storage.put("total_bytes", Math.addExact(originalBytes, derived.asLong()));
        else storage.putNull("total_bytes");
        storage.set("files", dataset.path("files"));
        storage.set("partitions", dataset.path("partitions"));
        boolean csv = scenario.format() == Format.CSV;
        raw.put("native_csv_sql", csv ? "UNAVAILABLE" : "NOT_APPLICABLE");
        raw.put("sql_mode", csv ? "PARQUET_DERIVED_FROM_CSV" : "PARQUET_NATIVE");

        var proof = raw.putObject("integrity");
        var path = query("SELECT \"$path\" FROM " + table + " LIMIT 1").results().path("rows").path(0).path(0).asText();
        String location = dataset.path("sql_location").asText().replaceFirst("^s3a:", "s3:");
        String original = dataset.path("data_uri").asText().replaceFirst("^s3a:", "s3:");
        var normalized = path.replaceFirst("^s3a:", "s3:");
        if (!location.endsWith("/")) location += "/";
        if (!normalized.startsWith(location) || !normalized.endsWith(".parquet")
                || (csv ? normalized.startsWith(original) : !normalized.startsWith(original))) {
            throw invalid("Le chemin interrogé par Trino ne correspond pas au format physique déclaré.");
        }
        proof.put("trino_path", path).put("rows", rows);
        proof.put("required_ingestion_checks", checkIngestion(result));
        checkPolicies(request, fields);
        var maskSql = BenchmarkSql.masking(fields, table);
        if (maskSql != null) {
            long violations = scalar(query(maskSql).results(), 0);
            proof.put("mask_violations", violations);
            if (violations != 0) throw invalid("Les données SQL ne respectent pas les politiques de protection.");
        }
        if (reference != null) {
            if (reference.count() != rows || !schema(reference.fields()).equals(schema(fields))) {
                throw invalid("Le nombre de lignes ou le schéma typé diffère de la référence.");
            }
            var difference = query(BenchmarkSql.coverage(fields, reference.table(), table)).results();
            long missing = scalar(difference, 0);
            long additional = scalar(difference, 1);
            proof.put("missing_rows", missing).put("additional_rows", additional);
            if (missing != 0 || additional != 0) throw invalid("Les valeurs typées diffèrent de la référence à multiplicité égale.");
        }
        proof.put("reference_table", reference == null ? table : reference.table());
        proof.put("schema_verified", true);
        store.checkpoint(id, ordinal, job, raw);

        var measured = raw.putObject("queries");
        Map<Query, JsonNode> answers = new EnumMap<>(Query.class);
        for (var key : request.queries()) {
            String sql = BenchmarkSql.statement(request, key, fields, table);
            var completed = query(sql);
            JsonNode values = completed.results().path("rows");
            if (key == Query.COUNT && scalar(completed.results(), 0) != rows) {
                throw invalid("COUNT(*) ne correspond pas au résultat d’ingestion.");
            }
            if (reference != null && !reference.answers().get(key).equals(values)) {
                throw invalid("Le résultat SQL diffère de la référence pour " + key + ".");
            }
            var observation = measured.putObject(key.name());
            observation.set("execution", completed.execution());
            observation.set("result", completed.results());
            answers.put(key, values);
            store.checkpoint(id, ordinal, job, raw);
        }
        return reference == null ? new Reference(table, fields, rows, answers) : reference;
    }

    private BenchmarkCatalog.Query query(String sql) throws InterruptedException {
        var observed = catalog.query(sql);
        if (!"COMPLETED".equals(observed.execution().path("state").asText()) || observed.results().path("truncated").asBoolean()) {
            throw invalid("Une requête de qualification ou de référence a échoué ou son résultat est tronqué.");
        }
        return observed;
    }

    private static long scalar(JsonNode result, int column) {
        return Long.parseLong(result.path("rows").path(0).path(column).asText());
    }

    private static int checkIngestion(JsonNode result) {
        int count = 0;
        for (var check : result.path("checks")) {
            if (check.path("required").asBoolean()) {
                if (!"PASS".equals(check.path("status").asText())) throw invalid("Un contrôle d’ingestion obligatoire a échoué.");
                count++;
            }
        }
        if (count == 0) throw invalid("Le manifeste ne contient aucun contrôle obligatoire.");
        return count;
    }

    private static void checkPolicies(Request request, JsonNode fields) {
        var published = new HashMap<String, String>();
        fields.forEach(field -> published.put(field.path("source_name").asText(), field.path("policy").asText()));
        for (var selected : request.columns()) {
            var policy = published.remove(selected.name());
            if (selected.policy() == Policy.EXCLUDE ? policy != null : !selected.policy().name().equals(policy)) {
                throw invalid("Le schéma publié diffère des politiques sélectionnées.");
            }
        }
        if (!published.isEmpty()) throw invalid("Le schéma publié contient une colonne non sélectionnée.");
    }

    private Map<String, JsonNode> schema(JsonNode fields) {
        var normalized = new HashMap<String, JsonNode>();
        fields.forEach(field -> {
            ObjectNode copy = ((ObjectNode) field).deepCopy();
            copy.remove("partition");
            normalized.put(field.path("name").asText(), copy);
        });
        return normalized;
    }

    private static void await(Supplier<JsonNode> state, String field, String success, String label) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofMinutes(20).toNanos();
        do {
            var current = state.get();
            var status = current.path(field).asText();
            if (success.equals(status)) return;
            if ("FAILED".equals(status)) throw invalid(label + " échouée. Consultez le job ou le dataset associé.");
            Thread.sleep(550);
        } while (System.nanoTime() < deadline);
        throw invalid(label + " interrompue après 20 minutes d’attente.");
    }

    private static String safeMessage(Throwable error) {
        if (error instanceof ApiFailure) return error.getMessage();
        if (error instanceof InterruptedException) return "Exécution interrompue.";
        return "L’exécution a échoué. Les résultats partiels et les identifiants des jobs sont conservés.";
    }
}

@Configuration(proxyBeanMethods=false)
class BenchmarkRuntime {
    @Bean
    ThreadPoolTaskScheduler benchmarkScheduler() {
        var scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.setThreadNamePrefix("benchmark-");
        return scheduler;
    }
}
