package dev.finedata.benchmarks.internal;

import static dev.finedata.benchmarks.internal.Benchmark.*;

import java.util.*;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

@Component
class BenchmarkComparison {
    record Statistic(int n, double min, double max, double mean, double median) {}
    record Summary(int scenarioIndex, Scenario configuration, String sqlMode, int completedSamples,
                   Map<String, Statistic> metrics) {}
    record Delta(double referenceMedian, double candidateMedian, Double reductionPercent) {}
    record Pair(int referenceIndex, int candidateIndex, String factor, boolean sqlComparable,
                Map<String, Delta> metrics) {}
    record Comparison(List<Summary> scenarios, List<Pair> pairs) {}

    Comparison compare(Request request, List<Run> runs) {
        List<Summary> summaries = new ArrayList<>();
        for (int index = 0; index < request.scenarios().size(); index++) {
            var scenario = request.scenarios().get(index);
            int current = index;
            var completed = runs.stream().filter(run -> run.scenarioIndex() == current && !run.warmup()
                    && run.state().equals("COMPLETED")).toList();
            var samples = new TreeMap<String,List<Double>>();
            for (var run : completed) {
                numbers(run.result()).forEach((key, value) -> samples.computeIfAbsent(key, ignored -> new ArrayList<>()).add(value));
            }
            var metrics = new TreeMap<String,Statistic>();
            samples.forEach((name, values) -> metrics.put(name, statistics(values)));
            summaries.add(new Summary(index, scenario, scenario.format() == Format.CSV
                    ? "PARQUET_DERIVED_FROM_CSV" : "PARQUET_NATIVE", completed.size(), metrics));
        }
        var pairs = new ArrayList<Pair>();
        for (int left = 0; left < summaries.size(); left++) {
            for (int right = left + 1; right < summaries.size(); right++) {
                var a = summaries.get(left);
                var b = summaries.get(right);
                if (a.completedSamples() != request.repetitions() || b.completedSamples() != request.repetitions()) continue;
                String factor = factor(a.configuration(), b.configuration());
                if (factor == null) continue;
                boolean sqlComparable = a.sqlMode().equals(b.sqlMode());
                var deltas = new TreeMap<String, Delta>();
                a.metrics().forEach((key, referenceValue) -> {
                    var candidateValue = b.metrics().get(key);
                    if (candidateValue == null || referenceValue.n() != request.repetitions()
                            || candidateValue.n() != request.repetitions() || !sqlComparable && key.startsWith("sql.")) return;
                    double reference = referenceValue.median();
                    double candidate = candidateValue.median();
                    deltas.put(key, new Delta(reference, candidate, reference == 0 ? null : (reference - candidate) / reference * 100));
                });
                pairs.add(new Pair(left, right, factor, sqlComparable, deltas));
            }
        }
        return new Comparison(summaries, pairs);
    }

    static String factor(Scenario a, Scenario b) {
        var differences = new ArrayList<String>();
        if (a.format() != b.format()) differences.add("FORMAT");
        if (a.compression() != b.compression()) differences.add("CODEC");
        if (!a.partitionBy().equals(b.partitionBy())) differences.add("PARTITION");
        if (!a.batchSize().equals(b.batchSize())) differences.add("BATCH_SIZE");
        return differences.size() == 1 ? differences.getFirst() : null;
    }

    static Statistic statistics(List<Double> samples) {
        var sorted = samples.stream().sorted().mapToDouble(Double::doubleValue).toArray();
        int n = sorted.length;
        double median = n % 2 == 1 ? sorted[n / 2] : (sorted[n / 2] + sorted[n / 2 - 1]) / 2;
        return new Statistic(n, sorted[0], sorted[n - 1], Arrays.stream(sorted).average().orElseThrow(), median);
    }

    static Map<String, Double> numbers(JsonNode result) {
        var values = new TreeMap<String, Double>();
        if (result == null || result.isNull()) return values;
        collect(values, "ingestion.", result.path("ingestion").path("metrics"));
        collect(values, "storage.", result.path("storage"));
        collect(values, "publication.", result.path("publication"));
        var queries = result.path("queries");
        for (var query : Query.values()) {
            var observation = queries.path(query.name());
            var prefix = "sql." + query.name() + ".";
            collect(values, prefix, observation.path("execution"));
            collect(values, prefix, observation.path("result"));
        }
        return values;
    }

    private static void collect(Map<String, Double> values, String prefix, JsonNode fields) {
        fields.properties().forEach(entry -> {
            if (entry.getValue().isNumber()) values.put(prefix + entry.getKey(), entry.getValue().asDouble());
        });
    }
}
