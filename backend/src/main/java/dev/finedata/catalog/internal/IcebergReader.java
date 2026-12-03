package dev.finedata.catalog.internal;

import static dev.finedata.catalog.internal.CatalogStore.fail;
import static dev.finedata.catalog.internal.IcebergData.*;
import static dev.finedata.catalog.internal.IcebergSql.*;
import static dev.finedata.catalog.internal.Publication.literal;

import java.sql.*;
import java.time.OffsetDateTime;
import java.util.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

@Service
@ConditionalOnProperty(name="finedata.iceberg-enabled", havingValue="true")
class IcebergReader {
    private final IcebergStore operations;
    private final CatalogStore catalog;
    private final TrinoAccess trino;

    IcebergReader(IcebergStore operations, CatalogStore catalog, TrinoAccess trino) {
        this.operations = operations;
        this.catalog = catalog;
        this.trino = trino;
    }

    Metadata describe(UUID id) {
        var entry = operations.table(id, true);
        return read(statement -> {
            long snapshotId = current(statement, id);
            var snapshot = snapshots(statement, id, " WHERE snapshot_id=" + snapshotId).getFirst();
            Map<String, String> policies = new HashMap<>();
            catalog.run(entry.sourceJob()).dataset().fields().forEach(field -> policies.put(field.name(), field.policy()));
            var fields = new ArrayList<Field>();
            try (var rows = statement.executeQuery("SHOW COLUMNS FROM " + table(id))) {
                while (rows.next()) fields.add(new Field(rows.getString(1), rows.getString(2),
                        policies.getOrDefault(rows.getString(1), "NONE")));
            }
            String sql = "SELECT count(*), COALESCE(sum(file_size_in_bytes),0) FROM "
                    + metadata(id, "files") + " WHERE content=0";
            long files;
            long bytes;
            try (var rows = statement.executeQuery(sql)) {
                rows.next();
                files = rows.getLong(1);
                bytes = rows.getLong(2);
            }
            long rows = scalar(statement, "SELECT count(*) FROM " + onSnapshot(id, snapshotId));
            String log = "SELECT max(timestamp) FROM " + metadata(id, "metadata_log_entries");
            OffsetDateTime modified;
            try (var entries = statement.executeQuery(log)) {
                entries.next();
                modified = entries.getTimestamp(1).toInstant().atOffset(java.time.ZoneOffset.UTC);
            }
            return new Metadata(entry, location(id), rows, bytes, files, snapshot, modified, fields);
        });
    }

    List<Snapshot> history(UUID id) {
        operations.table(id, true);
        return read(statement -> snapshots(statement, id, ""));
    }

    List<PartitionInfo> partitions(UUID id) {
        var table = operations.table(id, true);
        if (table.partition() == null) return List.of();
        return read(statement -> {
            var output = new ArrayList<PartitionInfo>();
            String sql = "SELECT json_format(CAST(\"partition\" AS json)),record_count,file_count,total_size FROM "
                    + metadata(id, "partitions") + " ORDER BY 1 LIMIT 100";
            try (var rows = statement.executeQuery(sql)) {
                while (rows.next()) output.add(new PartitionInfo(rows.getString(1), rows.getLong(2), rows.getLong(3), rows.getLong(4)));
            }
            return output;
        });
    }

    List<FileInfo> files(UUID id) {
        operations.table(id, true);
        return read(statement -> {
            var files = new ArrayList<FileInfo>();
            try (var rows = statement.executeQuery("SELECT file_path,file_size_in_bytes,record_count FROM "
                    + metadata(id, "files") + " WHERE content=0 ORDER BY file_path LIMIT 100")) {
                while (rows.next()) files.add(new FileInfo(rows.getString(1), rows.getLong(2), rows.getLong(3)));
            }
            return files;
        });
    }

    Preview preview(UUID id, String version, OffsetDateTime at) {
        operations.table(id, true);
        if (at != null && version != null) throw invalid("Choisissez un snapshot ou une date.");
        return read(statement -> {
            boolean historical = version != null || at != null;
            long snapshot;
            if (version != null) {
                snapshot = requireSnapshot(statement, id, version);
            } else if (at != null) {
                String sql = "SELECT snapshot_id FROM " + metadata(id, "history")
                        + " WHERE made_current_at <= from_iso8601_timestamp(" + literal(at.toInstant().toString())
                        + ") ORDER BY made_current_at DESC LIMIT 1";
                try (var rows = statement.executeQuery(sql)) {
                    if (!rows.next()) throw invalid("Aucun snapshot à cette date.");
                    snapshot = rows.getLong(1);
                }
            } else {
                snapshot = current(statement, id);
            }
            String relation = historical ? onSnapshot(id, snapshot) : table(id);
            try (var rows = statement.executeQuery("SELECT * FROM " + relation + " LIMIT 26")) {
                var meta = rows.getMetaData();
                int width = meta.getColumnCount();
                List<String> names = new ArrayList<>(width);
                for (int i = 1; i <= width; i++) names.add(meta.getColumnLabel(i));
                List<List<String>> output = new ArrayList<>();
                int budget = 128 * 1024;
                while (rows.next()) {
                    if (output.size() == 25) return new Preview(Long.toString(snapshot), historical, names, output, true);
                    List<String> row = new ArrayList<>(width);
                    for (int i = 1; i <= width; i++) {
                        String value = rows.getString(i);
                        if (value != null) budget -= value.length();
                        if (budget < 0) return new Preview(Long.toString(snapshot), historical, names, output, true);
                        row.add(value);
                    }
                    output.add(row);
                }
                return new Preview(Long.toString(snapshot), historical, names, output, false);
            }
        });
    }

    Comparison compare(UUID id, String from, String to) {
        operations.table(id, true);
        return read(statement -> {
            long left = requireSnapshot(statement, id, from);
            long right = requireSnapshot(statement, id, to);
            long a = scalar(statement, "SELECT count(*) FROM " + onSnapshot(id, left));
            long b = scalar(statement, "SELECT count(*) FROM " + onSnapshot(id, right));
            return new Comparison(Long.toString(left), Long.toString(right), a, b, b - a);
        });
    }

    static long current(Statement statement, UUID id) throws SQLException {
        return scalar(statement, "SELECT snapshot_id FROM " + metadata(id, "refs") + " WHERE name='main'");
    }

    static long scalar(Statement statement, String sql) throws SQLException {
        try (var rows = statement.executeQuery(sql)) {
            if (!rows.next() || rows.getObject(1) == null) throw new SQLException("Required Iceberg scalar is missing");
            return rows.getLong(1);
        }
    }

    static List<Snapshot> snapshots(Statement statement, UUID id, String filter) throws SQLException {
        String sql = """
                SELECT snapshot_id,parent_id,committed_at,operation,
                  try_cast(element_at(summary,'added-data-files') AS bigint),
                  try_cast(element_at(summary,'deleted-data-files') AS bigint),
                  try_cast(element_at(summary,'added-records') AS bigint),
                  try_cast(element_at(summary,'deleted-records') AS bigint)
                FROM %s%s ORDER BY committed_at DESC,snapshot_id DESC LIMIT 100
                """.formatted(metadata(id, "snapshots"), filter);
        var result = new ArrayList<Snapshot>();
        try (var rows = statement.executeQuery(sql)) {
            while (rows.next()) {
                result.add(new Snapshot(rows.getString(1), rows.getString(2), rows.getTimestamp(3).toInstant().atOffset(java.time.ZoneOffset.UTC),
                        rows.getString(4), rows.getObject(5, Long.class), rows.getObject(6, Long.class),
                        rows.getObject(7, Long.class), rows.getObject(8, Long.class)));
            }
        }
        return result;
    }

    private static long requireSnapshot(Statement statement, UUID id, String value) throws SQLException {
        long snapshot = parseSnapshot(value);
        if (snapshots(statement, id, " WHERE snapshot_id=" + snapshot).isEmpty()) throw invalid("Snapshot inconnu pour cette table.");
        return snapshot;
    }

    @FunctionalInterface
    private interface Read<T> { T run(Statement statement) throws SQLException; }

    private <T> T read(Read<T> action) {
        try (var connection = trino.query(); var statement = connection.createStatement()) {
            statement.setQueryTimeout(20);
            return action.run(statement);
        } catch (SQLException error) {
            throw fail(HttpStatus.SERVICE_UNAVAILABLE, "ICEBERG_READ_FAILED", "Les métadonnées ou données Iceberg sont indisponibles.");
        }
    }
}
