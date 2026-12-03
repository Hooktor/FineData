package dev.finedata.catalog.internal;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

final class IcebergData {
    enum Kind { CREATE, APPEND, ADD_COLUMN }
    enum Transform { IDENTITY, DAY, MONTH }
    enum ColumnType { VARCHAR, BIGINT, BOOLEAN, DATE, DECIMAL }

    record Partition(@NotNull Transform transform, @NotBlank @Size(max=128) String column) {}
    record Create(@NotBlank @Size(max=100) String name, UUID jobId, JsonNode ingestion, @Valid Partition partition) {}
    record Append(@NotNull UUID jobId) {}
    record AddColumn(@NotBlank @Pattern(regexp="[a-z][a-z0-9_]{0,62}") String name, @NotNull ColumnType type) {}

    record Table(UUID id, String name, Partition partition, UUID sourceJob, Instant publishedAt) {
        public String getTable() { return technicalName(id); }
        public String getTableFormat() { return "ICEBERG"; }
        public String getPhysicalFormat() { return "PARQUET"; }
    }
    record Operation(UUID id, UUID tableId, Kind kind, UUID jobId, String state, String snapshotId,
                     Long stagingMs, Long writeMs, Long verificationMs, String error) {}
    record Task(Operation operation, JsonNode payload, boolean attempted, Long baseline) {}
    record Snapshot(String snapshotId, String parentId, OffsetDateTime committedAt, String operation,
                    Long addedFiles, Long removedFiles, Long addedRows, Long removedRows) {}
    record Field(String name, String type, String policy) {}
    record Metadata(Table table, String location, long rows, long bytes, long files, Snapshot snapshot,
                    OffsetDateTime modifiedAt, List<Field> fields) {}
    record PartitionInfo(String key, long rows, long files, long bytes) {}
    record FileInfo(String path, long bytes, long rows) {}
    record Preview(String snapshotId, boolean historical, List<String> columns, List<List<String>> rows, boolean truncated) {}
    record Comparison(String from, String to, long fromRows, long toRows, long delta) {}

    static String technicalName(UUID id) { return "it_" + id.toString().replace("-", ""); }

    private IcebergData() {}
}
