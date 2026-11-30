package dev.finedata.ingestion.internal;

import dev.finedata.web.ApiFailure;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;

final class Ingestion {
    enum Policy { NONE, FULL_MASK, PARTIAL_MASK, HASH, NULLIFY, EXCLUDE }
    enum Format { PARQUET, CSV }
    enum Compression { UNCOMPRESSED, SNAPPY, ZSTD, GZIP }
    enum Status { PENDING, RUNNING, COMPLETED, FAILED }
    enum Stage { PENDING, EXTRACTING, VALIDATING, COMPLETED, FAILED }

    record Selection(@NotBlank @Size(max = 128) String name, @NotNull Policy policy) {}
    record Request(@NotNull UUID sourceId, @NotNull @Pattern(regexp = "[a-f0-9]{64}") String tableId,
                   @NotEmpty @Size(max = 128) List<@NotNull @Valid Selection> columns,
                   @NotNull @Pattern(regexp = "[a-z][a-z0-9_-]{0,62}") String destination,
                   @NotNull Format format, @NotNull Compression compression,
                   @Size(max = 4) List<@NotBlank @Size(max = 128) String> partitionBy,
                   @NotNull @Min(1) @Max(50000) Integer batchSize,
                   @NotNull @Min(1) @Max(5000) Integer fetchSize) {
        Request {
            if (partitionBy == null) partitionBy = List.of();
        }

        List<String> names() { return columns.stream().map(Selection::name).toList(); }

        void validate() {
            if (names().stream().distinct().count() != columns.size()
                    || partitionBy.stream().distinct().count() != partitionBy.size()
                    || !names().containsAll(partitionBy)) {
                throw invalid("Sélection de colonnes ou de partitions invalide.");
            }
            if (format == Format.PARQUET && compression == Compression.GZIP
                    || format == Format.CSV && compression != Compression.GZIP && compression != Compression.UNCOMPRESSED) {
                throw invalid("La compression sélectionnée est incompatible avec ce format.");
            }
        }
    }

    record Job(UUID id, Status status, Stage stage, Request request, String schema, String table,
               Instant createdAt, Instant startedAt, Instant finishedAt, Metrics metrics, String error) {}
    record Page(List<Job> items, int page, int size, long total) {}
    record Preview(List<String> columns, List<List<String>> rows) {}
    record FileEntry(String key, long bytes, long rows, String sha256) {}
    record Check(String name, String status, boolean required, String message) {}
    record Field(String sourceName, String name, String type, Integer precision, Integer scale,
                 boolean nullable, Policy policy, boolean partition) {}
    record Result(UUID jobId, String manifestUri, String dataUri, String schema, String table,
                  Request request, Metrics metrics, List<Field> fields, List<FileEntry> files, List<Check> checks) {}
    record Metrics(long rowsRead, long rowsWritten, long files, long partitions, long bytes, int columnsExported,
                   int columnsProtected, long extractionMs, long transformationMs, long writingMs,
                   long uploadMs, long durationMs, double rowsPerSecond) {}

    static ApiFailure invalid(String detail) {
        return new ApiFailure(HttpStatus.UNPROCESSABLE_ENTITY, "INGESTION_CONFIGURATION", detail);
    }
}
