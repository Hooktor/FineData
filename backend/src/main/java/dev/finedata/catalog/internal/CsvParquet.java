package dev.finedata.catalog.internal;

import static dev.finedata.catalog.internal.CatalogData.*;

import dev.finedata.ingestion.PublishedObjects;
import java.io.*;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.zip.GZIPInputStream;
import org.apache.parquet.example.data.Group;
import org.apache.parquet.example.data.simple.SimpleGroupFactory;
import org.apache.parquet.hadoop.example.ExampleParquetWriter;
import org.apache.parquet.hadoop.metadata.CompressionCodecName;
import org.apache.parquet.io.LocalOutputFile;
import org.apache.parquet.io.api.Binary;
import org.apache.parquet.schema.LogicalTypeAnnotation;
import org.apache.parquet.schema.MessageType;
import org.apache.parquet.schema.PrimitiveType.PrimitiveTypeName;
import org.apache.parquet.schema.Types;
import org.springframework.stereotype.Component;

@Component
class CsvParquet {
    record Materialization(long conversionNanos, long verifiedBytes) {}

    private final PublishedObjects objects;

    CsvParquet(PublishedObjects objects) { this.objects = objects; }

    Materialization materialize(Run run, String sourcePrefix, String targetPrefix) throws Exception {
        var fields = run.dataset().fields().stream().filter(field -> !field.partition()).toList();
        var schema = schema(fields);
        var directory = Files.createTempDirectory("finedata-csv-analytics-");
        long conversionNanos = 0;
        long verifiedBytes = 0;
        try {
            for (var file : run.inventory()) {
                var input = directory.resolve("ingested.csv");
                var parquet = directory.resolve("analytics.parquet");
                var digest = MessageDigest.getInstance("SHA-256");
                try {
                    try (var stream = new DigestInputStream(objects.read(file.key()), digest)) {
                        if (Files.copy(stream, input) != file.bytes()) throw new IOException("CSV size changed");
                    }
                    if (!HexFormat.of().formatHex(digest.digest()).equals(file.sha256())) throw new IOException("CSV hash changed");
                    long conversionStart = System.nanoTime();
                    try (var raw = Files.newInputStream(input);
                         var stream = file.key().endsWith(".gz") ? new GZIPInputStream(raw) : raw;
                         var reader = new PushbackReader(new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8)))) {
                        convert(reader, parquet, fields, schema, file.rows());
                    }
                    conversionNanos += System.nanoTime() - conversionStart;
                    var relative = file.key().substring(sourcePrefix.length()).replaceFirst("\\.csv(?:\\.gz)?$", ".parquet");
                    long outputBytes = Files.size(parquet);
                    objects.writeCatalogFile(parquet, targetPrefix + relative);
                    verifiedBytes += outputBytes;
                } finally {
                    Files.deleteIfExists(input);
                    Files.deleteIfExists(parquet);
                }
            }
        } finally {
            Files.deleteIfExists(directory);
        }
        return new Materialization(conversionNanos, verifiedBytes);
    }

    private void convert(PushbackReader reader, Path output, List<Field> fields, MessageType schema, long expected) throws IOException {
        if (!fields.stream().map(Field::name).toList().equals(row(reader))) throw new IOException("Invalid CSV header");
        long count = 0;
        var groups = new SimpleGroupFactory(schema);
        try (var writer = ExampleParquetWriter.builder(new LocalOutputFile(output)).withType(schema)
                .withCompressionCodec(CompressionCodecName.SNAPPY).withRowGroupSize(8L * 1024 * 1024).build()) {
            for (List<String> cells; (cells = row(reader)) != null;) {
                if (cells.size() != fields.size() || ++count > expected) throw new IOException("Invalid CSV shape");
                var group = groups.newGroup();
                for (int i=0; i<fields.size(); i++) append(group, fields.get(i), cells.get(i));
                writer.write(group);
            }
        }
        if (count != expected) throw new IOException("CSV row count differs from manifest");
    }

    static List<String> row(PushbackReader input) throws IOException {
        int start = input.read();
        if (start == -1) return null;
        var fields = new ArrayList<String>();
        long size = 0;
        for (;;) {
            int separator;
            if (start == '"') {
                var field = new StringBuilder();
                for (;;) {
                    int ch = input.read();
                    if (ch < 0) throw new EOFException("Unclosed CSV field");
                    if (ch == '"') {
                        separator = input.read();
                        if (separator != '"') break;
                    }
                    field.append((char) ch);
                    if (++size > 8L * 1024 * 1024) throw new IOException("CSV row exceeds budget");
                }
                fields.add(field.toString());
            } else {
                if (start != '\\' || input.read() != 'N') throw new IOException("Unexpected unquoted CSV value");
                fields.add(null);
                separator = input.read();
            }
            if (fields.size() > 128) throw new IOException("Too many CSV fields");
            if (separator == '\r' && input.read() == '\n') return fields;
            if (separator != ',') throw new IOException("Invalid CSV delimiter");
            start = input.read();
        }
    }

    private MessageType schema(List<Field> fields) {
        var schema = Types.buildMessage();
        for (var field : fields) {
            var physical = switch (field.type()) {
                case "INT", "DATE" -> PrimitiveTypeName.INT32;
                case "LONG", "TIMESTAMP" -> PrimitiveTypeName.INT64;
                case "BOOLEAN" -> PrimitiveTypeName.BOOLEAN;
                case "FLOAT" -> PrimitiveTypeName.FLOAT;
                case "DOUBLE" -> PrimitiveTypeName.DOUBLE;
                case "TEXT", "DECIMAL", "BINARY" -> PrimitiveTypeName.BINARY;
                default -> throw new IllegalArgumentException("Unsupported Hive column type");
            };
            var column = schema.optional(physical);
            switch (field.type()) {
                case "TEXT" -> column.as(LogicalTypeAnnotation.stringType());
                case "DECIMAL" -> column.as(LogicalTypeAnnotation.decimalType(field.scale(), field.precision()));
                case "DATE" -> column.as(LogicalTypeAnnotation.dateType());
                case "TIMESTAMP" -> column.as(LogicalTypeAnnotation.timestampType(false, LogicalTypeAnnotation.TimeUnit.NANOS));
                default -> { }
            }
            column.named(field.name());
        }
        return schema.named("finedata");
    }

    private void append(Group group, Field field, String value) {
        if (value == null) return;
        var name = field.name();
        switch (field.type()) {
            case "TEXT" -> group.add(name, value);
            case "INT" -> group.add(name, Integer.parseInt(value));
            case "LONG" -> group.add(name, Long.parseLong(value));
            case "BOOLEAN" -> {
                if (!value.equals("true") && !value.equals("false")) throw new IllegalArgumentException("Invalid boolean");
                group.add(name, Boolean.parseBoolean(value));
            }
            case "FLOAT" -> group.add(name, Float.parseFloat(value));
            case "DOUBLE" -> group.add(name, Double.parseDouble(value));
            case "DECIMAL" -> group.add(name, Binary.fromConstantByteArray(new BigDecimal(value)
                    .setScale(field.scale()).unscaledValue().toByteArray()));
            case "DATE" -> group.add(name, Math.toIntExact(LocalDate.parse(value).toEpochDay()));
            case "TIMESTAMP" -> group.add(name, ChronoUnit.NANOS.between(LocalDateTime.of(1970,1,1,0,0), LocalDateTime.parse(value)));
            case "BINARY" -> group.add(name, Binary.fromConstantByteArray(Base64.getDecoder().decode(value)));
            default -> throw new IllegalArgumentException("Unsupported Hive column type");
        }
    }
}
