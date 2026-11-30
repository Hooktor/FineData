package dev.finedata.ingestion.internal;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Random;
import java.util.UUID;
import software.amazon.awssdk.services.s3.model.S3Exception;

public final class StorageMultipartProbe {
    public static void main(String[] args) throws Exception {
        var secret = Files.readString(Path.of("/run/secrets/rustfs-ingestion")).strip();
        var key = "ingestion/qualification-probe/" + UUID.randomUUID() + "/payload";
        var file = Files.createTempFile("finedata-multipart-", ".data");
        byte[] payload = new byte[8 * 1024 * 1024 + 65536];
        new Random(710).nextBytes(payload);
        Files.write(file, payload);
        var digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(payload));
        try (var storage = new ObjectStorage(URI.create("http://rustfs:9000"), "finedata-lake", secret)) {
            var result = storage.upload(file, key, 0);
            try {
                require(result.bytes() == payload.length && result.sha256().equals(digest));
                payload[0] ^= 1;
                Files.write(file, payload);
                try {
                    storage.upload(file, key, 0);
                    throw new IOException("Multipart overwrite incorrectly succeeded");
                } catch (S3Exception error) {
                    require(error.statusCode() == 412 || error.statusCode() == 409);
                }
                System.out.printf("Multipart: %,d bytes, 2 parts, verified SHA-256, overwrite rejected%n", result.bytes());
            } finally {
                storage.discard(key);
            }
        } finally {
            Files.deleteIfExists(file);
        }
    }

    private static void require(boolean valid) throws IOException {
        if (!valid) throw new IOException("Storage multipart assertion failed");
    }
}
