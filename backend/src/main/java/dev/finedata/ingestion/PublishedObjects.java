package dev.finedata.ingestion;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.time.Instant;

public interface PublishedObjects {
    record Metadata(long bytes, Instant lastModified) {}
    Metadata inspect(String key);
    InputStream read(String key);
    void writeCatalogFile(Path path, String key) throws IOException;
}
