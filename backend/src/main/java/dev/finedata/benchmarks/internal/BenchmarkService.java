package dev.finedata.benchmarks.internal;

import static dev.finedata.benchmarks.internal.Benchmark.*;

import dev.finedata.web.ApiFailure;
import io.trino.jdbc.TrinoDriver;
import java.util.List;
import java.util.UUID;
import org.springframework.boot.SpringBootVersion;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

@Service
class BenchmarkService {
    record Export(Campaign campaign, List<Run> runs, BenchmarkComparison.Comparison comparison) {}

    private final BenchmarkStore store;
    private final BenchmarkComparison comparison;
    private final JsonMapper json;
    private final Environment properties;

    BenchmarkService(BenchmarkStore store, BenchmarkComparison comparison, JsonMapper json, Environment properties) {
        this.store = store;
        this.comparison = comparison;
        this.json = json;
        this.properties = properties;
    }

    Campaign create(Request request) {
        request.check();
        var environment = json.createObjectNode();
        environment.put("java", Runtime.version().toString());
        environment.put("spring_boot", SpringBootVersion.getVersion());
        environment.put("trino_jdbc", TrinoDriver.class.getPackage().getImplementationVersion());
        environment.put("processors_visible_to_api", Runtime.getRuntime().availableProcessors());
        environment.put("api_heap_max_bytes", Runtime.getRuntime().maxMemory());
        environment.put("os_arch", System.getProperty("os.arch"));
        environment.put("cache_controlled", false);
        environment.put("schedule", "SEQUENTIAL_ROTATING_ROUNDS");
        var declared = environment.putObject("compose_versions");
        for (var component : List.of("trino", "hive", "postgres", "rustfs", "sqlserver")) {
            declared.put(component, properties.getProperty("finedata.benchmark.version." + component));
        }
        return store.create(request, environment);
    }

    Campaign get(UUID id) { return store.get(id); }
    Campaign launch(UUID id) { return store.launch(id); }
    Page history(int page, int size) { return store.list(page, size); }
    List<Scenario> scenarios(UUID id) { return get(id).request().scenarios(); }
    List<Run> runs(UUID id) { return store.runs(id); }
    Dashboard dashboard() { return store.dashboard(); }

    BenchmarkComparison.Comparison compare(UUID id) { return export(id).comparison(); }

    Export export(UUID id) {
        var campaign = get(id);
        var runs = runs(id);
        return new Export(campaign, runs, comparison.compare(campaign.request(), runs));
    }

    String csv(UUID id) {
        var exported = export(id);
        var csv = new StringBuilder("campaign_id,ordinal,scenario_index,scenario,repetition,warmup,state,job_id,sql_mode,metric,value\r\n");
        for (var run : exported.runs()) {
            var scenario = exported.campaign().request().scenarios().get(run.scenarioIndex());
            String mode = run.result() == null ? "" : run.result().path("sql_mode").asText("");
            String prefix = id + "," + run.ordinal() + "," + run.scenarioIndex() + "," + cell(scenario.label())
                    + "," + run.repetition() + "," + run.warmup() + "," + run.state() + ","
                    + (run.jobId() == null ? "" : run.jobId()) + "," + mode + ",";
            var metrics = BenchmarkComparison.numbers(run.result());
            if (metrics.isEmpty()) csv.append(prefix).append(",\r\n");
            metrics.forEach((key, number) -> csv.append(prefix).append(key).append(",").append(number).append("\r\n"));
        }
        return csv.toString();
    }

    private static String cell(String original) {
        var trimmed = original.stripLeading();
        String value = !trimmed.isEmpty() && "=+-@".indexOf(trimmed.charAt(0)) >= 0 ? "'" + original : original;
        return "\"" + value.replace("\"", "\"\"") + "\"";
    }

    static ApiFailure invalidExport() {
        return new ApiFailure(HttpStatus.BAD_REQUEST, "BENCHMARK_EXPORT_FORMAT", "Format d’export attendu : csv ou json.");
    }
}
