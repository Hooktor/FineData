package dev.finedata.benchmarks.internal;

import static dev.finedata.benchmarks.internal.Benchmark.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class BenchmarkComparisonTest {
    private final BenchmarkComparison comparison = new BenchmarkComparison();
    private final JsonMapper json = JsonMapper.builder().build();

    @Test
    void retainsRawWarmupsButExcludesThemFromStatisticsAndNativeSqlComparisons() {
        var csv = new Scenario("CSV", Format.CSV, Codec.UNCOMPRESSED, List.of(), 1000);
        var parquet = new Scenario("Parquet", Format.PARQUET, Codec.UNCOMPRESSED, List.of(), 1000);
        var request = request(List.of(csv, parquet));
        var runs = new ArrayList<Run>();
        for (int index = 0; index < 2; index++) {
            runs.add(run(index, true, 9000, 300, "COMPLETED"));
            for (int sample : new int[] {30, 10, 20}) {
                runs.add(run(index, false, sample + index * 5, 150, "COMPLETED"));
            }
            runs.add(run(index, false, 10000, 300, "FAILED"));
        }
        var actual = comparison.compare(request, runs);
        var statistic = actual.scenarios().getFirst().metrics().get("storage.original_bytes");
        assertThat(statistic).isEqualTo(new BenchmarkComparison.Statistic(3, 10, 30, 20, 20));
        assertThat(actual.pairs()).hasSize(1);
        var pair = actual.pairs().getFirst();
        assertThat(pair.factor()).isEqualTo("FORMAT");
        assertThat(pair.sqlComparable()).isFalse();
        assertThat(pair.metrics()).doesNotContainKey("sql.COUNT.duration_ms");
        assertThat(pair.metrics().get("storage.original_bytes").reductionPercent()).isEqualTo(-25);
    }

    @Test
    void suppressesControlledDeltasWhenASecondFactorChangesOrMeasurementsAreIncomplete() {
        var base = new Scenario("Snappy", Format.PARQUET, Codec.SNAPPY, List.of(), 1000);
        var candidate = new Scenario("ZSTD et batch", Format.PARQUET, Codec.ZSTD, List.of(), 5000);
        var batch = new Scenario("Batch", Format.PARQUET, Codec.SNAPPY, List.of(), 5000);
        assertThat(BenchmarkComparison.factor(base, candidate)).isNull();
        assertThat(BenchmarkComparison.factor(base, batch)).isEqualTo("BATCH_SIZE");
        var data = comparison.compare(request(List.of(base, batch)), List.of(run(0, false, 100, 90, "COMPLETED")));
        assertThat(data.pairs()).isEmpty();
    }

    @Test
    void quotesPublishedIdentifiersAndComparesDuplicateMultiplicity() {
        var fields = json.readTree("""
                [{"source_name":"Amount in source","name":"amount","type":"DECIMAL","precision":18,"scale":2}]
                """);
        assertThat(BenchmarkSql.identifier("a\"b")).isEqualTo("\"a\"\"b\"");
        var coverage = BenchmarkSql.coverage(fields, "lake.finedata.first", "lake.finedata.second");
        assertThat(coverage).contains("SELECT \"amount\" FROM lake.finedata.first EXCEPT ALL SELECT \"amount\" FROM lake.finedata.second",
                "SELECT \"amount\" FROM lake.finedata.second EXCEPT ALL SELECT \"amount\" FROM lake.finedata.first");
    }

    private Run run(int index, boolean warmup, int bytes, int millis, String state) {
        var result = json.createObjectNode();
        result.putObject("storage").put("original_bytes", bytes).putNull("derived_bytes");
        result.putObject("queries").putObject("COUNT").putObject("execution").put("duration_ms", millis);
        return new Run(1, index, 1, warmup, null, state, result, null);
    }

    private static Request request(List<Scenario> scenarios) {
        return new Request("Contrôle", UUID.randomUUID(), "a".repeat(64),
                List.of(new Column("id", Policy.NONE)), scenarios, 1000, 1, 3,
                List.of(Query.COUNT), null, null, null, null, null, List.of());
    }
}
