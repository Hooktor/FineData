package dev.finedata.benchmarks.internal;

import dev.finedata.web.ApiFailure;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.JsonNode;

final class Benchmark {
    enum Format { CSV, PARQUET }
    enum Codec { UNCOMPRESSED, GZIP, SNAPPY, ZSTD }
    enum Policy { NONE, FULL_MASK, PARTIAL_MASK, HASH, NULLIFY, EXCLUDE }
    enum Query { COUNT, SUM, STATUS, PERIOD, PARTITION_FILTER, PROJECTION }

    record Column(@NotBlank @Size(max=128) String name, @NotNull Policy policy) {}
    record Scenario(@NotBlank @Size(max=80) String label, @NotNull Format format, @NotNull Codec compression,
                    @NotNull @Size(max=4) List<@NotBlank @Size(max=128) String> partitionBy, @NotNull Integer batchSize) {}
    record Request(@NotBlank @Size(max=100) String name, @NotNull UUID sourceId,
                   @NotNull @Pattern(regexp="[a-f0-9]{64}") String tableId,
                   @NotNull @Size(min=1,max=128) List<@NotNull @Valid Column> columns,
                   @NotNull @Size(min=2,max=12) List<@NotNull @Valid Scenario> scenarios,
                   @NotNull @Min(1) @Max(5000) Integer fetchSize,
                   @NotNull @Min(0) @Max(2) Integer warmup, @NotNull @Min(3) @Max(6) Integer repetitions,
                   @NotNull @Size(min=1,max=6) List<@NotNull Query> queries,
                   @Size(max=128) String amountColumn, @Size(max=128) String statusColumn,
                   @Size(max=128) String dateColumn, LocalDate periodStart, LocalDate periodEnd,
                   @Size(max=12) List<@NotBlank @Size(max=128) String> projection) {
        Request {
            if (projection == null) projection = List.of();
        }
        int expected() { return scenarios.size() * (warmup + repetitions); }

        void check() {
            var policies = new HashMap<String, Policy>();
            for (var column : columns) {
                if (policies.putIfAbsent(column.name(), column.policy()) != null) {
                    throw invalid("Une colonne ne peut être sélectionnée deux fois.");
                }
            }
            var labels = new HashSet<String>();
            var configurations = new HashSet<List<?>>();
            for (var scenario : scenarios) {
                if (!labels.add(scenario.label()) || !configurations.add(List.of(
                        scenario.format(), scenario.compression(), scenario.partitionBy(), scenario.batchSize()))) {
                    throw invalid("Chaque scénario doit avoir un nom et des paramètres distincts.");
                }
                boolean csv = scenario.format() == Format.CSV;
                boolean codecOk = scenario.compression() == Codec.UNCOMPRESSED
                        || (csv ? scenario.compression() == Codec.GZIP : scenario.compression() != Codec.GZIP);
                if (!codecOk || !Set.of(1000,5000,10000,50000).contains(scenario.batchSize())
                        || new HashSet<>(scenario.partitionBy()).size() != scenario.partitionBy().size()
                        || scenario.partitionBy().stream().anyMatch(name -> policies.get(name) != Policy.NONE)) {
                    throw invalid("Format, compression, batch ou colonnes de partition incompatibles.");
                }
            }
            if (new HashSet<>(queries).size() != queries.size()) throw invalid("Requêtes de référence en double.");
            if (queries.contains(Query.SUM) && policies.get(amountColumn) != Policy.NONE) {
                throw invalid("Choisissez une colonne numérique sans masquage pour SUM.");
            }
            if (queries.contains(Query.STATUS) && !policies.containsKey(statusColumn)
                    || queries.contains(Query.STATUS) && policies.get(statusColumn) == Policy.EXCLUDE) {
                throw invalid("Choisissez une colonne exportée pour l’agrégation par statut.");
            }
            if (queries.contains(Query.PERIOD) || queries.contains(Query.PARTITION_FILTER)) {
                if (policies.get(dateColumn) != Policy.NONE || periodStart == null || periodEnd == null
                        || !periodEnd.isAfter(periodStart) || periodStart.getYear() < 1 || periodEnd.getYear() > 9999) {
                    throw invalid("Choisissez une colonne DATE sans masquage et une période valide.");
                }
            }
            if (queries.contains(Query.PROJECTION) && (projection.isEmpty()
                    || new HashSet<>(projection).size() != projection.size()
                    || projection.stream().anyMatch(name -> !policies.containsKey(name) || policies.get(name) == Policy.EXCLUDE))) {
                throw invalid("Choisissez les colonnes exportées de la projection SQL.");
            }
        }
    }
    record Campaign(UUID id, Request request, JsonNode environment, String state, int completedRuns, int expectedRuns,
                    Instant createdAt, Instant startedAt, Instant finishedAt, String error) {}
    record Run(int ordinal, int scenarioIndex, int repetition, boolean warmup, UUID jobId,
               String state, JsonNode result, String error) {}
    record Page(List<Campaign> items, int page, int size, long total) {}
    record Activity(UUID id, String kind, String name, String state, Instant at) {}
    record Dashboard(long sources, long datasets, long successfulJobs, long failedJobs, long originalBytes,
                     long benchmarkCampaigns, List<Activity> recent) {}

    static ApiFailure invalid(String detail) {
        return new ApiFailure(HttpStatus.UNPROCESSABLE_ENTITY, "BENCHMARK_CONFIGURATION", detail);
    }
}
