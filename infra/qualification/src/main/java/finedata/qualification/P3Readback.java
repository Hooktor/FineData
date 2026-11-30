package finedata.qualification;

import java.io.*;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.sql.*;
import java.time.Duration;
import java.util.*;
import java.util.zip.GZIPInputStream;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.apache.hadoop.conf.Configuration;
import org.apache.parquet.hadoop.ParquetReader;
import org.apache.parquet.hadoop.example.GroupReadSupport;
import software.amazon.awssdk.auth.credentials.*;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;

public final class P3Readback {
    private static final String BUCKET = "finedata-lake";
    private static final Path EVIDENCE = Path.of("/evidence");

    public static void main(String[] args) throws Exception {
        var properties = new Properties();
        properties.setProperty("user", "finedata_reader");
        properties.setProperty("password", secret("demo-sqlserver-reader"));
        var hmac = Mac.getInstance("HmacSHA256");
        hmac.init(new SecretKeySpec(Base64.getDecoder().decode(secret("finedata-ingestion-hmac")), "HmacSHA256"));
        try (var source = DriverManager.getConnection(
                     "jdbc:sqlserver://demo-sqlserver:1433;databaseName=FineDataDemo;encrypt=true;trustServerCertificate=true;loginTimeout=5",
                     properties);
             var s3 = S3Client.builder().endpointOverride(URI.create("http://rustfs:9000")).region(Region.US_EAST_1)
                     .forcePathStyle(true).credentialsProvider(StaticCredentialsProvider.create(
                             AwsBasicCredentials.create("finedata-ingestion", secret("rustfs-ingestion"))))
                     .httpClientBuilder(UrlConnectionHttpClient.builder().socketTimeout(Duration.ofSeconds(15)))
                     .overrideConfiguration(configuration -> configuration.apiCallTimeout(Duration.ofSeconds(30))).build()) {
            source.setReadOnly(true);
            var customers = query(source, "SELECT customer_id,last_name,email FROM dbo.Customer", rows ->
                    new Customer(rows.getString(2), rows.getString(3)));
            var invoices = query(source, "SELECT invoice_id,CONVERT(varchar(10),invoice_date,23),amount FROM dbo.Invoice",
                    rows -> new Amount(rows.getString(2), rows.getBigDecimal(3)));
            var payments = query(source, "SELECT payment_id,CONVERT(varchar(10),payment_date,23),amount FROM dbo.Payment",
                    rows -> new Amount(rows.getString(2), rows.getBigDecimal(3)));
            customerFiles(s3, customers, hmac);
            invoiceFiles(s3, new HashMap<>(invoices));
            csvFiles(s3, invoices, "InvoiceCsv", false, "invoice_id", "invoice_date");
            csvFiles(s3, payments, "Payment", true, "payment_id", "payment_date");
            if (Files.exists(EVIDENCE.resolve("Failure.txt"))) {
                var prefix = Files.readString(EVIDENCE.resolve("Failure.txt")).strip();
                require(s3.listObjectsV2(r -> r.bucket(BUCKET).prefix(prefix)).keyCount() == 0,
                        "A rejected run left published objects");
                System.out.println("FAILED job: no object in its RustFS version prefix");
            }
        }
    }

    private static void customerFiles(S3Client s3, Map<Long, Customer> baseline, Mac hmac) throws Exception {
        int expectedCount = baseline.size();
        for (var file : files("Customer")) {
            long count = parquet(s3, file, row -> {
                var source = baseline.remove(row.getLong("customer_id", 0));
                require(source != null, "Customer ID missing or duplicated");
                var mask = row.getString("last_name", 0);
                var pseudonym = row.getString("email", 0);
                var expected = HexFormat.of().formatHex(hmac.doFinal(source.email().getBytes(StandardCharsets.UTF_8)));
                require(!mask.equals(source.lastName()) && mask.equals("****") && !pseudonym.equals(source.email())
                        && pseudonym.equals(expected), "Original value or incorrect protection in Customer Parquet");
            });
            require(count == file.rows(), "Customer file row count mismatch");
        }
        require(baseline.isEmpty(), "Missing Customers");
        System.out.printf("Customer Snappy: %,d rows, masking and HMAC match SQL Server, originals absent in every protected field%n",
                expectedCount);
    }

    private static void invoiceFiles(S3Client s3, Map<Long, Amount> baseline) throws Exception {
        int expectedCount = baseline.size();
        var partitions = new HashSet<String>();
        for (var file : files("InvoiceParquet")) {
            var matcher = java.util.regex.Pattern.compile("/invoice_date=(\\d{4}-\\d{2}-\\d{2})/").matcher(file.key());
            require(matcher.find(), "Non Hive-style partition path");
            var date = matcher.group(1);
            partitions.add(date);
            long count = parquet(s3, file, row -> {
                var source = baseline.remove(row.getLong("invoice_id", 0));
                require(source != null && source.date().equals(date), "Invoice ID or date partition mismatch");
                require(!row.getType().containsField("invoice_date"), "Partition column repeated in Parquet schema");
                var amount = new BigDecimal(new BigInteger(row.getBinary("amount", 0).getBytes()), 2);
                require(source.value().equals(amount), "Exact DECIMAL invoice amount mismatch");
            });
            require(count == file.rows(), "Invoice Parquet file row count mismatch");
        }
        require(baseline.isEmpty(), "Missing Invoices");
        System.out.printf("Invoice ZSTD: %,d rows, %d Hive-style date partitions, every DECIMAL matches SQL Server%n",
                expectedCount, partitions.size());
    }

    private static void csvFiles(S3Client s3, Map<Long, Amount> baseline, String scenario, boolean compressed,
                                 String idName, String dateName) throws Exception {
        int expectedCount = baseline.size();
        for (var file : files(scenario)) {
            var local = download(s3, file);
            try (var raw = Files.newInputStream(local);
                 var input = compressed ? new GZIPInputStream(raw) : raw;
                 var reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
                var header = Arrays.asList(simpleFixtureCsv(reader.readLine()));
                int id = header.indexOf(idName), date = header.indexOf(dateName), amount = header.indexOf("amount");
                require(id >= 0 && date >= 0 && amount >= 0, "CSV headers missing");
                long count = 0;
                for (String line; (line = reader.readLine()) != null;) {
                    var cells = simpleFixtureCsv(line);
                    var source = baseline.remove(Long.parseLong(cells[id]));
                    require(source != null && source.date().equals(cells[date])
                            && source.value().equals(new BigDecimal(cells[amount])), "CSV row differs from SQL Server");
                    count++;
                }
                require(count == file.rows(), "CSV file row count mismatch");
            } finally {
                Files.deleteIfExists(local);
            }
        }
        require(baseline.isEmpty(), "Missing CSV records");
        System.out.printf("%s: %,d rows, dates and exact decimal values match SQL Server%n", scenario, expectedCount);
    }

    private static String[] simpleFixtureCsv(String line) {
        // The Invoice and Payment demo rows contain no embedded commas, quotes or line breaks.
        return Arrays.stream(line.split(",", -1)).map(cell -> {
            require(cell.length() >= 2 && cell.startsWith("\"") && cell.endsWith("\""), "Malformed demo CSV cell");
            return cell.substring(1, cell.length() - 1);
        }).toArray(String[]::new);
    }

    private static long parquet(S3Client s3, File file, java.util.function.Consumer<org.apache.parquet.example.data.Group> row)
            throws Exception {
        var local = download(s3, file);
        try (var reader = ParquetReader.builder(new GroupReadSupport(), new org.apache.hadoop.fs.Path(local.toUri()))
                .withConf(new Configuration()).build()) {
            long count = 0;
            for (var value = reader.read(); value != null; value = reader.read()) {
                row.accept(value);
                count++;
            }
            return count;
        } finally {
            Files.deleteIfExists(local);
        }
    }

    private static Path download(S3Client s3, File file) throws Exception {
        var directory = Files.createTempDirectory("p3-verification-");
        var local = directory.resolve("data");
        s3.getObject(builder -> builder.bucket(BUCKET).key(file.key()), local);
        try {
            require(Files.size(local) == file.bytes(), "Object size differs from REST inventory");
            try (var input = new java.security.DigestInputStream(Files.newInputStream(local), MessageDigest.getInstance("SHA-256"))) {
                input.transferTo(OutputStream.nullOutputStream());
                require(HexFormat.of().formatHex(input.getMessageDigest().digest()).equals(file.sha256()),
                        "Object SHA-256 differs from REST inventory");
            }
            local.toFile().deleteOnExit();
            directory.toFile().deleteOnExit();
            return local;
        } catch (Exception error) {
            Files.deleteIfExists(local);
            Files.deleteIfExists(directory);
            throw error;
        }
    }

    private static List<File> files(String name) throws IOException {
        var files = new ArrayList<File>();
        for (var line : Files.readAllLines(EVIDENCE.resolve(name + ".tsv"))) {
            var tokens = line.split("\t");
            files.add(new File(tokens[0], tokens[1], Long.parseLong(tokens[2]), Long.parseLong(tokens[3])));
        }
        require(!files.isEmpty(), "REST inventory is empty");
        return files;
    }

    private static <T> Map<Long, T> query(Connection source, String sql, Read<T> read) throws SQLException {
        var baseline = new HashMap<Long, T>();
        try (var statement = source.createStatement(); var rows = statement.executeQuery(sql)) {
            while (rows.next()) baseline.put(rows.getLong(1), read.get(rows));
        }
        return baseline;
    }

    private static String secret(String key) throws IOException { return Files.readString(Path.of("/run/secrets", key)).strip(); }
    private static void require(boolean condition, String error) {
        if (!condition) throw new IllegalStateException(error);
    }

    private interface Read<T> { T get(ResultSet rows) throws SQLException; }
    private record File(String key, String sha256, long bytes, long rows) {}
    private record Customer(String lastName, String email) {}
    private record Amount(String date, BigDecimal value) {}
}
