package dev.finedata.catalog.internal;

import static dev.finedata.catalog.internal.CatalogData.*;
import static dev.finedata.catalog.internal.CatalogStore.fail;

import dev.finedata.ingestion.PublishedObjects;
import java.io.IOException;
import java.net.URI;
import java.sql.*;
import java.util.*;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

@Service
class Publication {
    record Metrics(Long conversionUs, Long derivationUs, long publicationUs, Long totalPublicationUs,
                   Long derivedBytes, String physicalFormat, String verifiedDdl) {}
    private static final System.Logger LOG = System.getLogger(Publication.class.getName());
    private final CatalogStore store;
    private final TrinoAccess trino;
    private final PublishedObjects objects;
    private final CsvParquet csv;
    private final JsonMapper json;
    private volatile boolean ready;

    Publication(CatalogStore store, TrinoAccess trino, PublishedObjects objects, CsvParquet csv, JsonMapper json) {
        this.store = store;
        this.trino = trino;
        this.objects = objects;
        this.csv = csv;
        this.json = json;
    }

    @EventListener(ApplicationReadyEvent.class)
    void recover() { store.recover(); ready = true; }

    @Scheduled(fixedDelay = 800, scheduler = "catalogScheduler")
    void poll() {
        if (!ready) return;
        var id = store.claim();
        if (id == null) return;
        try {
            publish(store.run(id));
        } catch (dev.finedata.web.ApiFailure error) {
            store.failed(id, error.getMessage());
        } catch (SQLException error) {
            store.failed(id, "Trino ou Hive a refusé la publication. Vérifiez la disponibilité du catalogue et relancez.");
            System.getLogger(getClass().getName()).log(System.Logger.Level.WARNING, "Catalog SQL failure. SQL state {0}, code {1}", error.getSQLState(), error.getErrorCode());
        } catch (Exception error) {
            store.failed(id, "Le schéma, le manifeste ou ses fichiers n’ont pas pu être vérifiés.");
            System.getLogger(getClass().getName()).log(System.Logger.Level.WARNING, "Catalog artifact failure {0}", error.getClass().getSimpleName());
        }
    }

    private void publish(Run run) throws Exception {
        long publicationStart = System.nanoTime();
        var dataset = run.dataset();
        var uri = URI.create(dataset.dataUri());
        if (!"s3".equals(uri.getScheme()) || uri.getHost() == null || !uri.getHost().matches("[a-z0-9.-]+")
                || !uri.getPath().matches("/ingestion/[a-z0-9_-]+/" + dataset.id() + "/data/")) {
            throw new IOException("Invalid data URI");
        }
        var prefix = uri.getPath().substring(1);
        if (!dataset.manifestUri().equals("s3://" + uri.getHost() + "/" + prefix.replaceFirst("data/$", "manifest.json"))) {
            throw new IOException("Invalid manifest URI");
        }
        verifyManifest(run, prefix);
        var ordered = new ArrayList<>(dataset.fields().stream().filter(field -> !field.partition()).toList());
        var partitions = run.partitionBy().stream().map(name -> dataset.fields().stream()
                .filter(field -> field.sourceName().equals(name) && field.partition()).findFirst().orElseThrow()).toList();
        ordered.addAll(partitions);
        var columns = String.join(", ", ordered.stream().map(field -> identifier(field.name()) + " " + type(field)).toList());
        var options = partitions.isEmpty() ? "" : ", partitioned_by=ARRAY[" + String.join(",",
                partitions.stream().map(field -> literal(field.name())).toList()) + "]";
        long derivationNanos = 0;
        CsvParquet.Materialization materialization = null;
        try (var connection = trino.publication(); var statement = connection.createStatement()) {
            statement.setQueryTimeout(30);
            statement.execute("CREATE SCHEMA IF NOT EXISTS lake.finedata");
            String location = dataset.sqlLocation();
            if (location == null) {
                var sqlPrefix = prefix;
                if (dataset.format().equals("CSV")) {
                    sqlPrefix = prefix.replaceFirst("data/$", "catalog/" + UUID.randomUUID() + "/data/");
                    long derivationStart = System.nanoTime();
                    materialization = csv.materialize(run, prefix, sqlPrefix);
                    derivationNanos = System.nanoTime() - derivationStart;
                } else if (!dataset.format().equals("PARQUET")) {
                    throw new IOException("Unknown format");
                }
                location = "s3a://" + uri.getHost() + "/" + sqlPrefix;
                store.location(dataset.id(), location);
            }
            var stage = "st_" + dataset.table().substring(3);
            if (!tableExists(statement, dataset.table())) {
                if (!tableExists(statement, stage)) {
                    statement.execute("CREATE TABLE lake.finedata." + stage + " (" + columns + ") WITH (format='PARQUET', external_location="
                            + literal(location) + options + ")");
                }
                verifyTable(statement, stage, location, ordered);
                if (!partitions.isEmpty()) {
                    statement.execute("CALL lake.system.sync_partition_metadata('finedata'," + literal(stage) + ",'ADD')");
                }
                verifyCount(statement, stage, dataset.rows());
                statement.execute("ALTER TABLE lake.finedata." + stage + " RENAME TO " + dataset.table());
            }
            String ddl = verifyTable(statement, dataset.table(), location, ordered);
            verifyCount(statement, dataset.table(), dataset.rows());
            try (var reader = trino.query(); var test = reader.createStatement()) {
                test.setQueryTimeout(15);
                try (var rows = test.executeQuery("SELECT * FROM lake.finedata." + dataset.table() + " LIMIT 1")) {
                    if (rows.next() != (dataset.rows() > 0)) throw new IOException("Read identity returned unexpected row count");
                }
            }
            long elapsed = System.nanoTime() - publicationStart;
            long publicationNanos = elapsed - derivationNanos;
            boolean csvInput = dataset.format().equals("CSV");
            Long derivedBytes = csvInput ? null : 0L;
            if (materialization != null) derivedBytes = materialization.verifiedBytes();
            store.complete(dataset.id(), location, new Metrics(
                    materialization == null ? null : materialization.conversionNanos() / 1000,
                    materialization == null ? null : derivationNanos / 1000,
                    publicationNanos / 1000, csvInput && materialization == null ? null : elapsed / 1000,
                    derivedBytes, csvInput ? "PARQUET_DERIVED_FROM_CSV" : "PARQUET_NATIVE", ddl));
            if (materialization != null) {
                LOG.log(System.Logger.Level.INFO, String.format(Locale.ROOT,
                        "csv_derivation dataset=%s input_bytes=%d derived_verified_bytes=%d conversion_us=%d derivation_us=%d publication_us=%d",
                        dataset.id(), dataset.bytes(), materialization.verifiedBytes(),
                        materialization.conversionNanos() / 1000, derivationNanos / 1000, publicationNanos / 1000));
            }
        }
    }

    private void verifyManifest(Run run, String prefix) throws IOException {
        var dataset = run.dataset();
        try (var input = objects.read(prefix.replaceFirst("data/$", "manifest.json"))) {
            byte[] raw = input.readNBytes(2 * 1024 * 1024 + 1);
            if (raw.length > 2 * 1024 * 1024) throw new IOException("Manifest too large");
            var manifest = json.readTree(raw);
            if (!dataset.id().toString().equals(manifest.path("job_id").asText())
                    || !dataset.dataUri().equals(manifest.path("data_uri").asText())
                    || !dataset.fields().equals(json.convertValue(manifest.path("fields"), new TypeReference<List<Field>>() {}))
                    || !run.inventory().equals(json.convertValue(manifest.path("files"), new TypeReference<List<File>>() {}))
                    || dataset.checks().stream().noneMatch(check -> check.name().equals("OBJECT_SHA256"))
                    || dataset.checks().stream().anyMatch(check -> check.required() && !check.status().equals("PASS"))
                    || run.inventory().stream().anyMatch(file -> !file.key().startsWith(prefix)
                        || !file.key().substring(prefix.length()).matches("(?:[a-z0-9_]+=[a-zA-Z0-9_-]+/)*part-[0-9]+\\.(?:parquet|csv(?:\\.gz)?)"))
                    || run.inventory().stream().mapToLong(File::rows).sum() != dataset.rows()
                    || run.inventory().stream().mapToLong(File::bytes).sum() != dataset.bytes()) {
                throw new IOException("Manifest differs from verified ingestion");
            }
        }
    }

    List<ObjectInfo> files(UUID id, String prefix, int page, int size) {
        var run = store.run(id);
        if (!run.dataset().state().equals("PUBLISHED")) throw fail(HttpStatus.CONFLICT, "DATASET_UNPUBLISHED", "Publication requise.");
        String root = URI.create(run.dataset().dataUri()).getPath().substring(1);
        return run.inventory().stream().filter(file -> file.key().startsWith(root + prefix))
                .skip((long) page * size).limit(size).map(file -> {
                    var metadata = objects.inspect(file.key());
                    if (metadata.bytes() != file.bytes()) throw fail(HttpStatus.CONFLICT, "OBJECT_CHANGED", "Taille différente du manifeste.");
                    var path = file.key().substring(root.length());
                    String partition = path.contains("/") ? path.substring(0, path.lastIndexOf('/')) : "";
                    return new ObjectInfo(path, metadata.bytes(), metadata.lastModified(), file.rows(), file.sha256(), partition, run.dataset().format());
                }).toList();
    }

    List<String> partitions(UUID id) {
        var run = store.run(id);
        if (!run.dataset().state().equals("PUBLISHED")) return List.of();
        String root = URI.create(run.dataset().dataUri()).getPath().substring(1);
        return run.inventory().stream().map(file -> file.key().substring(root.length())).filter(path -> path.contains("/"))
                .map(path -> path.substring(0, path.lastIndexOf('/'))).distinct().sorted().toList();
    }

    static String identifier(String name) {
        if (!name.matches("[a-z][a-z0-9_]{0,300}")) throw new IllegalArgumentException("Invalid catalog identifier");
        return "\"" + name + "\"";
    }

    static String literal(String text) { return "'" + text.replace("'", "''") + "'"; }

    static String type(Field field) {
        return switch (field.type()) {
            case "TEXT" -> "varchar";
            case "INT" -> "integer";
            case "LONG" -> "bigint";
            case "DECIMAL" -> {
                if (field.precision() < 1 || field.precision() > 38 || field.scale() < 0 || field.scale() > field.precision()) {
                    throw new IllegalArgumentException("Invalid decimal precision");
                }
                yield "decimal(" + field.precision() + "," + field.scale() + ")";
            }
            case "FLOAT" -> "real";
            case "DOUBLE" -> "double";
            case "BOOLEAN" -> "boolean";
            case "DATE" -> "date";
            case "TIMESTAMP" -> "timestamp(9)";
            case "BINARY" -> "varbinary";
            default -> throw fail(HttpStatus.UNPROCESSABLE_ENTITY, "UNSUPPORTED_HIVE_TYPE", "Type Hive indisponible : " + field.type());
        };
    }

    private boolean tableExists(Statement statement, String table) throws SQLException {
        try (var rows = statement.executeQuery("SHOW TABLES FROM lake.finedata LIKE " + literal(table))) {
            while (rows.next()) if (table.equals(rows.getString(1))) return true;
            return false;
        }
    }

    private String verifyTable(Statement statement, String table, String uri, List<Field> fields) throws SQLException, IOException {
        String definition;
        try (var rows = statement.executeQuery("SHOW CREATE TABLE lake.finedata." + table)) {
            if (!rows.next()) throw new IOException("Missing table definition");
            definition = rows.getString(1);
            var location = java.util.regex.Pattern.compile("external_location = '([^']+)'").matcher(definition);
            if (!location.find() || !location.group(1).replaceFirst("/$", "").equals(uri.replaceFirst("/$", ""))
                    || !definition.contains("format = 'PARQUET'")) throw new IOException("Existing table has different ownership metadata");
        }
        try (var rows = statement.executeQuery("DESCRIBE lake.finedata." + table)) {
            for (var field : fields) {
                if (!rows.next() || !rows.getString(1).equals(field.name())
                        || !rows.getString(2).replace(" ", "").equals(type(field))) throw new IOException("Existing schema is different");
            }
            if (rows.next()) throw new IOException("Existing schema has more columns");
        }
        return definition;
    }

    private void verifyCount(Statement statement, String table, long expected) throws SQLException, IOException {
        try (var rows = statement.executeQuery("SELECT count(*) FROM lake.finedata." + table)) {
            if (!rows.next() || rows.getLong(1) != expected) throw new IOException("SQL count differs from manifest");
        }
    }
}
