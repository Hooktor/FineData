package dev.finedata.ingestion.internal;

import static dev.finedata.ingestion.internal.Ingestion.*;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPOutputStream;
import org.apache.parquet.example.data.simple.SimpleGroupFactory;
import org.apache.parquet.hadoop.example.ExampleParquetWriter;
import org.apache.parquet.hadoop.metadata.CompressionCodecName;
import org.apache.parquet.io.LocalOutputFile;

final class ExportFiles implements AutoCloseable {
    private static final int MAX_WRITERS = 3;
    private static final int MAX_PARTITIONS = 1024;
    private static final int MAX_FILES = 2048;
    private static final int TARGET_ROWS = 250_000;
    private static final long TARGET_BYTES = 16 * 1024 * 1024;
    private final ExportSchema schema;
    private final Request request;
    private final ObjectStorage storage;
    private final String root;
    private final Path temporary;
    private final SequencedMap<String, Segment> open = new LinkedHashMap<>(4, .75f, true);
    private final Set<String> partitions = new HashSet<>();
    private final List<String> attempted = new ArrayList<>();
    final List<FileEntry> files = new ArrayList<>();
    long writeNanos, uploadNanos, written, bytes;
    private int sequence;

    ExportFiles(ExportSchema schema, Request request, ObjectStorage storage, String root) throws IOException {
        this.schema = schema;
        this.request = request;
        this.storage = storage;
        this.root = root;
        temporary = Files.createTempDirectory("finedata-export-");
    }

    void write(Object[] row, long logicalBytes) throws IOException {
        var partition = new StringJoiner("/");
        for (var column : schema.partitions) {
            var value = row[schema.columns.indexOf(column)];
            partition.add(column.output().name() + "=" + (value == null ? "__HIVE_DEFAULT_PARTITION__" : ExportSchema.text(value)));
        }
        var name = partition.toString();
        if (!name.isEmpty() && partitions.add(name) && partitions.size() > MAX_PARTITIONS) {
            throw invalid("Limite de 1 024 partitions atteinte.");
        }
        var segment = open.get(name);
        if (segment == null) {
            if (open.size() == MAX_WRITERS) finish(open.sequencedKeySet().getFirst());
            segment = create(name);
            open.put(name, segment);
        }
        long time = System.nanoTime();
        segment.writer.write(row);
        writeNanos += System.nanoTime() - time;
        written++;
        segment.rows++;
        segment.logicalBytes += logicalBytes;
        if (segment.rows >= TARGET_ROWS || segment.logicalBytes >= TARGET_BYTES) finish(name);
    }

    private Segment create(String partition) throws IOException {
        if (sequence >= MAX_FILES) throw invalid("Limite de 2 048 fichiers atteinte.");
        String suffix = request.format() == Format.PARQUET ? ".parquet"
                : request.compression() == Compression.GZIP ? ".csv.gz" : ".csv";
        var name = String.format(Locale.ROOT, "part-%06d%s", ++sequence, suffix);
        var path = temporary.resolve(name);
        var key = root + "data/" + (partition.isEmpty() ? "" : partition + "/") + name;
        var fileColumns = schema.fileColumns();
        long time = System.nanoTime();
        var writer = request.format() == Format.PARQUET ? parquet(path, fileColumns) : csv(path, fileColumns);
        writeNanos += System.nanoTime() - time;
        return new Segment(path, key, writer);
    }

    private RowWriter parquet(Path path, List<ExportSchema.Binding> columns) throws IOException {
        var type = schema.parquet();
        var writer = ExampleParquetWriter.builder(new LocalOutputFile(path)).withType(type)
                .withCompressionCodec(CompressionCodecName.valueOf(request.compression().name()))
                .withRowGroupSize(8L * 1024 * 1024).withPageSize(64 * 1024)
                .withDictionaryEncoding(false).build();
        var groups = new SimpleGroupFactory(type);
        return new RowWriter() {
            public void write(Object[] row) throws IOException {
                var group = groups.newGroup();
                for (var column : columns) ExportSchema.append(group, column, row[schema.columns.indexOf(column)]);
                writer.write(group);
            }
            public void close() throws IOException { writer.close(); }
        };
    }

    private RowWriter csv(Path path, List<ExportSchema.Binding> columns) throws IOException {
        OutputStream raw = Files.newOutputStream(path, StandardOpenOption.CREATE_NEW);
        try {
            var stream = request.compression() == Compression.GZIP ? new GZIPOutputStream(raw) : raw;
            var writer = new BufferedWriter(new OutputStreamWriter(stream, StandardCharsets.UTF_8));
            writer.write(String.join(",", columns.stream().map(column -> quote(column.output().name())).toList()));
            writer.write("\r\n");
            return new RowWriter() {
                public void write(Object[] row) throws IOException {
                    var fields = new StringJoiner(",");
                    for (var column : columns) fields.add(quote(ExportSchema.text(row[schema.columns.indexOf(column)])));
                    writer.write(fields + "\r\n");
                }
                public void close() throws IOException { writer.close(); }
            };
        } catch (IOException | RuntimeException error) {
            raw.close();
            throw error;
        }
    }

    static String quote(String value) { return value == null ? "\\N" : '"' + value.replace("\"", "\"\"") + '"'; }

    void finish() throws IOException {
        if (written == 0 && schema.partitions.isEmpty()) open.put("", create(""));
        while (!open.isEmpty()) finish(open.sequencedKeySet().getFirst());
    }

    private void finish(String partition) throws IOException {
        var segment = open.remove(partition);
        long time = System.nanoTime();
        segment.writer.close();
        writeNanos += System.nanoTime() - time;
        time = System.nanoTime();
        var file = storage.upload(segment.path, segment.key, segment.rows);
        attempted.add(segment.key);
        files.add(file);
        bytes += file.bytes();
        uploadNanos += System.nanoTime() - time;
        Files.delete(segment.path);
    }

    int partitions() { return partitions.size(); }

    void discard() {
        for (var key : attempted) {
            try {
                storage.discard(key);
            } catch (RuntimeException error) {
                System.getLogger(ExportFiles.class.getName()).log(System.Logger.Level.WARNING, "Unpublished object cleanup failed");
            }
        }
    }

    @Override
    public void close() {
        for (var segment : open.values()) {
            try { segment.writer.close(); }
            catch (IOException error) {
                System.getLogger(ExportFiles.class.getName()).log(System.Logger.Level.WARNING, "Local export writer close failed");
            }
        }
        try (var paths = Files.list(temporary)) {
            for (var path : paths.toList()) Files.deleteIfExists(path);
            Files.deleteIfExists(temporary);
        } catch (IOException error) {
            System.getLogger(ExportFiles.class.getName()).log(System.Logger.Level.WARNING, "Local export cleanup failed");
        }
    }

    private interface RowWriter extends Closeable { void write(Object[] row) throws IOException; }

    private static final class Segment {
        final Path path;
        final String key;
        final RowWriter writer;
        long rows, logicalBytes;

        Segment(Path path, String key, RowWriter writer) {
            this.path = path;
            this.key = key;
            this.writer = writer;
        }
    }
}
