package dev.finedata.ingestion.internal;

import static dev.finedata.ingestion.internal.Ingestion.*;

import dev.finedata.connectors.Connector.Table;
import dev.finedata.sources.SourceReader;
import dev.finedata.web.ApiFailure;
import java.io.IOException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;
import javax.crypto.Mac;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

@Service
class Pipeline {
    private final SourceReader sources;
    private final Protection protection;
    private final ObjectStorage storage;
    private final JobStore jobs;
    private final JsonMapper json;

    Pipeline(SourceReader sources, Protection protection, ObjectStorage storage, JobStore jobs, JsonMapper json) {
        this.sources = sources;
        this.protection = protection;
        this.storage = storage;
        this.jobs = jobs;
        this.json = json;
    }

    Preview preview(Request request) {
        request.validate();
        int limit = Math.min(10, Math.max(1, 128 / request.columns().size()));
        return sources.scan(request.sourceId(), request.tableId(), request.names(), Math.min(limit, request.fetchSize()),
                limit, List.of(), (table, columns, rows) -> {
                    var schema = new ExportSchema(request, table, columns);
                    var mac = protection.session();
                    var projection = new ArrayList<List<String>>();
                    while (rows.next()) {
                        var row = new ArrayList<String>();
                        for (var column : schema.columns) {
                            var value = Protection.apply(column.output().policy(), ExportSchema.read(rows, column), mac);
                            var text = ExportSchema.text(value);
                            if (text != null && text.codePointCount(0, text.length()) > 256) {
                                text = text.substring(0, text.offsetByCodePoints(0, 256)) + "…";
                            }
                            row.add(text);
                        }
                        projection.add(row);
                    }
                    return new Preview(schema.columns.stream().map(column -> column.output().name()).toList(), projection);
                });
    }

    Result execute(UUID id) {
        var request = jobs.job(id).request();
        var clock = new Counters();
        return sources.scan(request.sourceId(), request.tableId(), request.names(), request.fetchSize(), 0, request.partitionBy(),
                (table, columns, rows) -> export(id, request, table, new ExportSchema(request, table, columns), rows, clock));
    }

    private Result export(UUID id, Request request, Table table, ExportSchema schema, ResultSet rows, Counters clock)
            throws SQLException {
        var root = "ingestion/" + request.destination() + "/" + id + "/";
        var manifest = root + "manifest.json";
        var mac = protection.session();
        clock.extraction += System.nanoTime() - clock.start;
        try (var output = new ExportFiles(schema, request, storage, root)) {
            try {
                jobs.progress(id, Stage.EXTRACTING, table.schema(), table.name(), clock.metrics(output, schema, request));
                while (read(rows, clock)) {
                    var values = project(schema, rows, mac, clock);
                    output.write(values.row, values.bytes);
                    if (clock.read % request.batchSize() == 0) {
                        jobs.progress(id, Stage.EXTRACTING, table.schema(), table.name(), clock.metrics(output, schema, request));
                    }
                }
                jobs.progress(id, Stage.VALIDATING, table.schema(), table.name(), clock.metrics(output, schema, request));
                output.finish();
                long rowsStored = output.files.stream().mapToLong(FileEntry::rows).sum();
                if (clock.read != output.written || clock.read != rowsStored) throw new IOException("Comptages incohérents.");
                var checks = List.of(
                        new Check("ROW_COUNT", "PASS", true, "Nombre de lignes lues, écrites et inventoriées identique."),
                        new Check("OBJECT_SHA256", "PASS", true, "Taille et SHA-256 vérifiés par relecture de chaque objet."));
                var result = new Result(id, storage.uri(manifest), storage.uri(root + "data/"), table.schema(), table.name(),
                        request, clock.metrics(output, schema, request), schema.columns.stream().map(ExportSchema.Binding::output).toList(),
                        List.copyOf(output.files), checks);
                storage.manifest(manifest, json.writeValueAsBytes(result));
                return result;
            } catch (Exception error) {
                output.discard();
                jobs.progress(id, Stage.VALIDATING, table.schema(), table.name(), clock.metrics(output, schema, request));
                throw error;
            }
        } catch (IOException error) {
            throw new ApiFailure(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE, "EXPORT_IO_FAILED",
                    "Vérifiez l’espace temporaire et l’intégrité des objets RustFS.");
        }
    }

    private static boolean read(ResultSet rows, Counters clock) throws SQLException {
        long time = System.nanoTime();
        boolean next = rows.next();
        clock.extraction += System.nanoTime() - time;
        if (next) clock.read++;
        return next;
    }

    private static Projected project(ExportSchema schema, ResultSet rows, Mac mac, Counters clock) throws SQLException {
        var values = new Object[schema.columns.size()];
        long bytes = 0;
        for (int i = 0; i < values.length; i++) {
            var column = schema.columns.get(i);
            long time = System.nanoTime();
            var raw = ExportSchema.read(rows, column);
            clock.extraction += System.nanoTime() - time;
            time = System.nanoTime();
            var value = Protection.apply(column.output().policy(), raw, mac);
            values[i] = value;
            bytes += switch (value) {
                case String text -> text.length() * 3L + 16;
                case byte[] binary -> binary.length * 2L + 16;
                case null, default -> 32;
            };
            clock.transformation += System.nanoTime() - time;
            if (bytes > 4L * 1024 * 1024) throw invalid("Une ligne exportée dépasse la limite de 4 Mio.");
        }
        return new Projected(values, bytes);
    }

    private record Projected(Object[] row, long bytes) {}

    private static final class Counters {
        final long start = System.nanoTime();
        long read, extraction, transformation;

        Metrics metrics(ExportFiles files, ExportSchema schema, Request request) {
            long duration = System.nanoTime() - start;
            return new Metrics(read, files.written, files.files.size(), files.partitions(), files.bytes,
                    schema.columns.size(), (int) request.columns().stream().filter(column -> column.policy() != Policy.NONE).count(),
                    millis(extraction), millis(transformation), millis(files.writeNanos), millis(files.uploadNanos),
                    millis(duration), duration == 0 ? 0 : files.written * 1_000_000_000d / duration);
        }

        private static long millis(long nanos) { return nanos / 1_000_000; }
    }
}
