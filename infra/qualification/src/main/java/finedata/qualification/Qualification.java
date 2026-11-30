package finedata.qualification;

import org.apache.hadoop.conf.Configuration;
import org.apache.parquet.example.data.simple.SimpleGroupFactory;
import org.apache.parquet.hadoop.example.ExampleParquetWriter;
import org.apache.parquet.hadoop.metadata.CompressionCodecName;
import org.apache.parquet.io.LocalOutputFile;
import org.apache.parquet.schema.MessageTypeParser;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.CompletedMultipartUpload;
import software.amazon.awssdk.services.s3.model.CompletedPart;
import software.amazon.awssdk.services.s3.model.S3Exception;

import java.math.BigDecimal;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;

import static java.nio.file.StandardOpenOption.CREATE_NEW;

public final class Qualification {
    private static final String BUCKET = "finedata-lake";
    private static final String PREFIX = "qualification/";
    private static final Path BACKUP = Path.of("/backup");
    private static final int PART_BYTES = 8 * 1024 * 1024;

    private Qualification() {}

    public static void main(String[] args) throws Exception {
        if (args.length != 2 || !args[1].matches("[a-z][a-z0-9_]{0,30}")) {
            throw new IllegalArgumentException("Usage: smoke|verify|backup|restore <lowercase identifier>");
        }
        String command = args[0];
        String id = args[1];
        long started = System.nanoTime();
        try (var writer = client("writer", secret("writer"))) {
            switch (command) {
                case "smoke" -> {
                    verifyS3(writer, id);
                    publishFixtures(writer, id);
                    verifyPublished(writer, id);
                }
                case "verify" -> verifyPublished(writer, id);
                case "backup" -> backup(writer, id);
                case "restore" -> restore(writer, id);
                default -> throw new IllegalArgumentException("Unknown qualification command");
            }
        } catch (S3Exception e) {
            throw new IllegalStateException("S3 request failed, HTTP " + e.statusCode()
                    + ", code " + (e.awsErrorDetails() == null ? "unknown" : e.awsErrorDetails().errorCode()));
        }
        System.out.printf("%s %s passed in %.3f s%n", command, id, (System.nanoTime() - started) / 1e9);
    }

    private static S3Client client(String identity, String password) {
        return S3Client.builder()
                .endpointOverride(URI.create("http://rustfs:9000"))
                .region(Region.US_EAST_1)
                .forcePathStyle(true)
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create("finedata-" + identity, password)))
                .httpClientBuilder(UrlConnectionHttpClient.builder()
                        .connectionTimeout(Duration.ofSeconds(5))
                        .socketTimeout(Duration.ofSeconds(15)))
                .overrideConfiguration(config -> config.apiCallTimeout(Duration.ofSeconds(45)))
                .build();
    }

    private static String secret(String name) throws Exception {
        return Files.readString(Path.of("/run/secrets/rustfs_" + name)).strip();
    }

    private static void verifyS3(S3Client writer, String id) throws Exception {
        String probe = PREFIX + id + "/probe/";
        byte[] payload = "FineData — données de qualification".getBytes(StandardCharsets.UTF_8);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> put(writer, probe + "first", payload));
            var second = executor.submit(() -> put(writer, probe + "second", payload));
            first.get();
            second.get();
        }
        String first = probe + "first";
        check(writer.headObject(r -> r.bucket(BUCKET).key(first)).contentLength() == payload.length, "HEAD size");
        expectExistingKey(writer, first);
        check(sha256(payload).equals(sha256(get(writer, first))), "GET checksum");
        byte[] range = writer.getObjectAsBytes(r -> r.bucket(BUCKET).key(first).range("bytes=2-5")).asByteArray();
        check(Arrays.equals(range, Arrays.copyOfRange(payload, 2, 6)), "GET range");
        check(keys(writer, probe).equals(List.of(first, probe + "second")), "paginated LIST");
        writer.deleteObject(r -> r.bucket(BUCKET).key(first));
        check(!keys(writer, probe).contains(first), "DELETE object");

        try (var reader = client("reader", secret("reader"));
             var invalid = client("reader", "invalid-qualification-key")) {
            check(Arrays.equals(payload, get(reader, probe + "second")), "reader can get");
            expectDenied(() -> put(reader, probe + "forbidden", payload));
            expectDenied(() -> get(invalid, probe + "second"));
        }
        verifyMultipart(writer, probe);
        System.out.println("S3 assertions passed");
    }

    private static void verifyMultipart(S3Client client, String probe) throws Exception {
        String key = probe + "multipart";
        byte[] first = new byte[PART_BYTES];
        byte[] second = new byte[PART_BYTES];
        new java.util.Random(1).nextBytes(first);
        new java.util.Random(2).nextBytes(second);
        String upload = client.createMultipartUpload(r -> r.bucket(BUCKET).key(key)).uploadId();
        boolean complete = false;
        try {
            var parts = List.of(uploadPart(client, key, upload, 1, first), uploadPart(client, key, upload, 2, second));
            client.completeMultipartUpload(r -> r.bucket(BUCKET).key(key).uploadId(upload)
                    .multipartUpload(CompletedMultipartUpload.builder().parts(parts).build()));
            complete = true;
        } finally {
            if (!complete) {
                client.abortMultipartUpload(r -> r.bucket(BUCKET).key(key).uploadId(upload));
            }
        }
        var digest = MessageDigest.getInstance("SHA-256");
        digest.update(first);
        digest.update(second);
        check(HexFormat.of().formatHex(digest.digest()).equals(sha256(get(client, key))), "multipart checksum");

        String abandoned = probe + "abandoned";
        String other = client.createMultipartUpload(r -> r.bucket(BUCKET).key(abandoned)).uploadId();
        try {
            uploadPart(client, abandoned, other, 1, first);
        } finally {
            client.abortMultipartUpload(r -> r.bucket(BUCKET).key(abandoned).uploadId(other));
        }
        var pending = client.listMultipartUploads(r -> r.bucket(BUCKET).prefix(probe)).uploads();
        check(pending.isEmpty() && !keys(client, probe).contains(abandoned), "aborted upload is absent");
    }

    private static CompletedPart uploadPart(S3Client client, String key, String upload, int number, byte[] bytes) {
        var part = client.uploadPart(r -> r.bucket(BUCKET).key(key).uploadId(upload).partNumber(number),
                RequestBody.fromBytes(bytes));
        return CompletedPart.builder().partNumber(number).eTag(part.eTag()).build();
    }

    private static void publishFixtures(S3Client client, String id) throws Exception {
        String root = PREFIX + id + "/";
        var fixtures = Map.of(
                root + "parquet/invoice_date=2026-11-01/part-0.parquet",
                parquet(1, Arrays.asList("12.34", "0.01", null)),
                root + "parquet/invoice_date=2026-11-02/part-0.parquet",
                parquet(4, List.of("-2.35", "20.00", "0.00")),
                root + "csv/part-0.csv", "1,Québec\n2,الدار البيضاء\n".getBytes(StandardCharsets.UTF_8));
        Files.createDirectories(BACKUP);
        var manifest = new ArrayList<String>();
        for (String key : fixtures.keySet().stream().sorted().toList()) {
            var bytes = fixtures.get(key);
            put(client, key, bytes);
            manifest.add(key + "\t" + sha256(bytes));
        }
        Files.write(BACKUP.resolve(id + ".sha256.tsv"), manifest, CREATE_NEW);

        try (var connection = sql(); var statement = connection.createStatement()) {
            statement.execute("CREATE SCHEMA IF NOT EXISTS lake.p1");
            statement.execute("""
                    CREATE TABLE lake.p1.invoice_%s (
                        id BIGINT, amount DECIMAL(18,2), invoice_day DATE, city VARCHAR, invoice_date DATE
                    ) WITH (format = 'PARQUET', partitioned_by = ARRAY['invoice_date'], external_location = '%s')
                    """.formatted(id, s3(root + "parquet/")));
            statement.execute("CALL lake.system.sync_partition_metadata('p1', 'invoice_" + id + "', 'ADD')");
            statement.execute("""
                    CREATE TABLE lake.p1.csv_%s (id VARCHAR, city VARCHAR)
                    WITH (format = 'CSV', external_location = '%s')
                    """.formatted(id, s3(root + "csv/")));
        }
    }

    private static byte[] parquet(long start, List<String> amounts) throws Exception {
        var schema = MessageTypeParser.parseMessageType("""
                message invoice {
                  required int64 id;
                  optional int64 amount (DECIMAL(18,2));
                  required int32 invoice_day (DATE);
                  required binary city (STRING);
                }
                """);
        var groups = new SimpleGroupFactory(schema);
        var path = Files.createTempFile("p1-parquet-", ".parquet");
        try {
            Files.delete(path);
            try (var output = ExampleParquetWriter.builder(new LocalOutputFile(path)).withType(schema)
                    .withConf(new Configuration(false)).withCompressionCodec(CompressionCodecName.SNAPPY)
                    .withDictionaryEncoding(false).build()) {
                var cities = List.of("Québec", "الدار البيضاء", "東京");
                var date = LocalDate.of(2026, 11, start == 1 ? 1 : 2);
                for (int index = 0; index < amounts.size(); index++) {
                    var row = groups.newGroup()
                            .append("id", start + index)
                            .append("invoice_day", Math.toIntExact(date.toEpochDay()))
                            .append("city", cities.get(index));
                    if (amounts.get(index) != null) {
                        row.append("amount", new BigDecimal(amounts.get(index)).unscaledValue().longValueExact());
                    }
                    output.write(row);
                }
            }
            return Files.readAllBytes(path);
        } finally {
            Files.deleteIfExists(path);
        }
    }

    private static void verifyPublished(S3Client client, String id) throws Exception {
        var expected = manifest(BACKUP.resolve(id + ".sha256.tsv"), PREFIX + id + "/");
        check(expected.size() == 3, "fixture manifest size");
        for (var entry : expected.entrySet()) {
            check(entry.getValue().equals(sha256(get(client, entry.getKey()))), "fixture checksum");
        }
        String table = "lake.p1.invoice_" + id;
        try (var connection = sql(); var statement = connection.createStatement()) {
            try (var rows = statement.executeQuery("SELECT count(*), count_if(amount IS NULL), sum(amount), "
                    + "count_if(invoice_day <> invoice_date), count_if(city = 'الدار البيضاء') FROM " + table)) {
                check(rows.next() && rows.getLong(1) == 6 && rows.getLong(2) == 1
                        && new BigDecimal("30.00").equals(rows.getBigDecimal(3))
                        && rows.getLong(4) == 0 && rows.getLong(5) == 2, "Parquet values and aggregate");
            }
            try (var rows = statement.executeQuery("SELECT typeof(id), typeof(amount), typeof(invoice_day) FROM "
                    + table + " WHERE id = 1")) {
                check(rows.next() && rows.getString(1).equals("bigint") && rows.getString(2).equals("decimal(18,2)")
                        && rows.getString(3).equals("date"), "Parquet logical types");
            }
            check(count(statement, "SELECT count(*) FROM lake.p1.\"invoice_" + id + "$partitions\"") == 2,
                    "catalog partition count");
            for (int day : List.of(1, 2)) {
                check(count(statement, "SELECT count(*) FROM " + table
                        + " WHERE invoice_date = DATE '2026-11-0" + day + "'") == 3, "partition filter");
            }
            check(count(statement, "SELECT count(*) FROM lake.p1.csv_" + id
                    + " WHERE (id = '1' AND city = 'Québec') OR (id = '2' AND city = 'الدار البيضاء')") == 2,
                    "external CSV values");
        }
        System.out.println("Parquet, CSV and Hive catalog assertions passed");
    }

    private static void backup(S3Client client, String name) throws Exception {
        Path directory = BACKUP.resolve(name);
        Files.createDirectory(directory);
        var lines = new ArrayList<String>();
        for (String key : keys(client, PREFIX)) {
            byte[] bytes = get(client, key);
            String hash = sha256(bytes);
            Path file = directory.resolve(hash);
            if (!Files.exists(file)) {
                Files.write(file, bytes, CREATE_NEW);
            }
            lines.add(key + "\t" + hash);
        }
        check(!lines.isEmpty(), "snapshot contains objects");
        Files.write(directory.resolve("objects.tsv"), lines, CREATE_NEW);
        System.out.println("Backed up " + lines.size() + " objects");
    }

    private static void restore(S3Client client, String name) throws Exception {
        Path directory = BACKUP.resolve(name);
        var entries = manifest(directory.resolve("objects.tsv"), PREFIX);
        check(!entries.isEmpty() && keys(client, PREFIX).isEmpty(), "restore requires a fresh qualification prefix");
        for (var entry : entries.entrySet()) {
            check(entry.getValue().equals(sha256(Files.readAllBytes(directory.resolve(entry.getValue())))),
                    "backup object checksum");
        }
        for (var entry : entries.entrySet()) {
            put(client, entry.getKey(), Files.readAllBytes(directory.resolve(entry.getValue())));
        }
        check(new HashSet<>(keys(client, PREFIX)).equals(entries.keySet()), "restored object inventory");
        for (var entry : entries.entrySet()) {
            check(entry.getValue().equals(sha256(get(client, entry.getKey()))), "restored object checksum");
        }
        System.out.println("Restored " + entries.size() + " objects");
    }

    private static Map<String, String> manifest(Path path, String prefix) throws Exception {
        return Files.readAllLines(path).stream().map(line -> line.split("\t", -1)).collect(Collectors.toMap(
                row -> {
                    check(row.length == 2 && row[0].startsWith(prefix) && row[0].matches("[a-zA-Z0-9_/=.-]+")
                            && !row[0].contains("..") && row[1].matches("[0-9a-f]{64}"), "valid manifest record");
                    return row[0];
                },
                row -> row[1]));
    }

    private static Connection sql() throws Exception {
        DriverManager.setLoginTimeout(10);
        return DriverManager.getConnection("jdbc:trino://trino:8080/lake/p1", "p1-qualification", null);
    }

    private static long count(Statement statement, String query) throws Exception {
        try (var rows = statement.executeQuery(query)) {
            check(rows.next(), "count result");
            return rows.getLong(1);
        }
    }

    private static List<String> keys(S3Client client, String prefix) {
        return client.listObjectsV2Paginator(r -> r.bucket(BUCKET).prefix(prefix).maxKeys(1)).contents().stream()
                .map(item -> item.key()).sorted().toList();
    }

    private static byte[] get(S3Client client, String key) {
        return client.getObjectAsBytes(r -> r.bucket(BUCKET).key(key)).asByteArray();
    }

    private static void put(S3Client client, String key, byte[] bytes) {
        client.putObject(r -> r.bucket(BUCKET).key(key).ifNoneMatch("*"), RequestBody.fromBytes(bytes));
    }

    private static String s3(String key) {
        return "s3a://" + BUCKET + "/" + key;
    }

    private static void expectExistingKey(S3Client client, String key) {
        try {
            put(client, key, new byte[] {0});
        } catch (S3Exception e) {
            check(e.statusCode() == 412, "conditional PUT refuses overwrite");
            return;
        }
        throw new IllegalStateException("S3 overwrote an object protected by If-None-Match");
    }

    private static String sha256(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    private static void expectDenied(Runnable action) {
        try {
            action.run();
        } catch (S3Exception e) {
            check(e.statusCode() == 401 || e.statusCode() == 403, "S3 authorization refusal");
            return;
        }
        throw new IllegalStateException("S3 accepted an unauthorized operation");
    }

    private static void check(boolean condition, String assertion) {
        if (!condition) {
            throw new IllegalStateException("Qualification failed: " + assertion);
        }
    }
}
