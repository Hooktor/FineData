package dev.finedata.ingestion.internal;

import static dev.finedata.ingestion.internal.Ingestion.*;

import dev.finedata.ingestion.PublishedObjects;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.checksums.RequestChecksumCalculation;
import software.amazon.awssdk.core.checksums.ResponseChecksumValidation;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.*;

@Component
final class ObjectStorage implements AutoCloseable, PublishedObjects {
    private static final int PART_SIZE = 8 * 1024 * 1024;
    private final S3Client s3;
    private final String bucket;

    ObjectStorage(@Value("${FINEDATA_S3_ENDPOINT:http://rustfs:9000}") URI endpoint,
                  @Value("${FINEDATA_S3_BUCKET:finedata-lake}") String bucket,
                  @Value("${rustfs-ingestion:}") String secret) {
        this.bucket = bucket;
        if (secret.isBlank()) throw new IllegalStateException("Identité RustFS d’ingestion absente.");
        s3 = S3Client.builder().endpointOverride(endpoint).region(Region.US_EAST_1).forcePathStyle(true)
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("finedata-ingestion", secret.strip())))
                .httpClientBuilder(UrlConnectionHttpClient.builder().connectionTimeout(Duration.ofSeconds(5))
                        .socketTimeout(Duration.ofSeconds(20)))
                .requestChecksumCalculation(RequestChecksumCalculation.WHEN_REQUIRED)
                .responseChecksumValidation(ResponseChecksumValidation.WHEN_REQUIRED)
                .overrideConfiguration(configuration -> configuration.apiCallAttemptTimeout(Duration.ofSeconds(25))
                        .apiCallTimeout(Duration.ofSeconds(80)).retryStrategy(software.amazon.awssdk.retries.StandardRetryStrategy.builder().maxAttempts(3).build()))
                .build();
    }

    String uri(String key) { return "s3://" + bucket + "/" + key; }

    @Override
    public Metadata inspect(String key) {
        requireIngestionKey(key);
        var response = s3.headObject(request -> request.bucket(bucket).key(key));
        return new Metadata(response.contentLength(), response.lastModified());
    }

    @Override
    public java.io.InputStream read(String key) {
        requireIngestionKey(key);
        return s3.getObject(request -> request.bucket(bucket).key(key));
    }

    @Override
    public void writeCatalogFile(Path path, String key) throws IOException {
        requireIngestionKey(key);
        if (!key.matches("ingestion/[a-z0-9_-]+/[a-f0-9-]+/catalog/[a-f0-9-]+/data/.+")) {
            throw new IllegalArgumentException("Invalid catalog object key");
        }
        upload(path, key, 0);
    }

    private void requireIngestionKey(String key) {
        if (!key.matches("ingestion/[a-z0-9_-]+/[a-f0-9-]+/[a-zA-Z0-9_=/.-]+")
                || key.contains("/../") || key.endsWith("/..")) {
            throw new IllegalArgumentException("Invalid ingestion object key");
        }
    }

    FileEntry upload(Path path, String key, long rows) throws IOException {
        long length = Files.size(path);
        String expected;
        try (var input = Files.newInputStream(path)) {
            expected = sha256(input);
        }
        if (length >= PART_SIZE) {
            multipart(path, key);
        } else {
            s3.putObject(builder -> builder.bucket(bucket).key(key).ifNoneMatch("*"), RequestBody.fromFile(path));
        }
        verifyOwned(key, length, expected);
        return new FileEntry(key, length, rows, expected);
    }

    void manifest(String key, byte[] content) throws IOException {
        var sha = HexFormat.of().formatHex(digest().digest(content));
        s3.putObject(builder -> builder.bucket(bucket).key(key).ifNoneMatch("*").contentType("application/json"),
                RequestBody.fromBytes(content));
        verifyOwned(key, content.length, sha);
    }

    private void verifyOwned(String key, long length, String expected) throws IOException {
        try {
            verify(key, length, expected);
        } catch (IOException | RuntimeException error) {
            try {
                discard(key);
            } catch (RuntimeException cleanup) {
                error.addSuppressed(cleanup);
            }
            throw error;
        }
    }

    private void verify(String key, long length, String expected) throws IOException {
        var info = s3.headObject(builder -> builder.bucket(bucket).key(key));
        if (info.contentLength() != length) throw new IOException("Taille distante différente de la taille locale.");
        try (var body = s3.getObject(builder -> builder.bucket(bucket).key(key))) {
            if (!expected.equals(sha256(body))) throw new IOException("Contrôle SHA-256 distant en échec.");
        }
    }

    private void multipart(Path path, String key) throws IOException {
        String upload = s3.createMultipartUpload(builder -> builder.bucket(bucket).key(key)).uploadId();
        try (var data = Files.newInputStream(path)) {
            var parts = new ArrayList<CompletedPart>();
            for (int number = 1;; number++) {
                byte[] bytes = data.readNBytes(PART_SIZE);
                if (bytes.length == 0) break;
                final int partNumber = number;
                var result = s3.uploadPart(builder -> builder.bucket(bucket).key(key).uploadId(upload).partNumber(partNumber),
                        RequestBody.fromBytes(bytes));
                parts.add(CompletedPart.builder().partNumber(partNumber).eTag(result.eTag()).build());
            }
            s3.completeMultipartUpload(builder -> builder.bucket(bucket).key(key).uploadId(upload)
                    .ifNoneMatch("*").multipartUpload(payload -> payload.parts(parts)));
        } catch (IOException | RuntimeException error) {
            try {
                s3.abortMultipartUpload(builder -> builder.bucket(bucket).key(key).uploadId(upload));
            } catch (RuntimeException cleanup) {
                error.addSuppressed(cleanup);
            }
            throw error;
        }
    }

    void discard(String key) {
        s3.deleteObject(builder -> builder.bucket(bucket).key(key));
    }

    private static MessageDigest digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException(error);
        }
    }

    private static String sha256(java.io.InputStream input) throws IOException {
        var sha = digest();
        new DigestInputStream(input, sha).transferTo(java.io.OutputStream.nullOutputStream());
        return HexFormat.of().formatHex(sha.digest());
    }

    @Override
    public void close() { s3.close(); }
}
