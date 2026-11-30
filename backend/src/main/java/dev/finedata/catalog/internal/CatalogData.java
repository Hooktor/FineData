package dev.finedata.catalog.internal;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

final class CatalogData {
    static final String CATALOG = "lake";
    static final String SCHEMA = "finedata";

    record Field(String sourceName, String name, String type, Integer precision, Integer scale,
                 boolean nullable, String policy, boolean partition) {}
    record File(String key, long bytes, long rows, String sha256) {}
    record Check(String name, String status, boolean required, String message) {}
    record Dataset(UUID id, String name, UUID sourceId, String sourceName, String sourceSchema,
                   String sourceTable, String catalog, String schema, String table, String format,
                   String compression, long rows, int columns, long bytes, int files, int partitions,
                   String dataUri, String manifestUri, String sqlLocation, Instant createdAt,
                   Instant publishedAt, String state, String error, List<Field> fields,
                   List<Check> checks, List<Selection> selections) {}
    record Selection(String name, String policy) {}
    record ObjectInfo(String key, long bytes, Instant lastModified, long rows, String sha256, String partition, String format) {}
    record Listing<T>(List<T> items, int page, int size, long total) {}
    record Namespace(String name) {}
    record Run(Dataset dataset, List<File> inventory, List<String> partitionBy) {}

    static String table(UUID id) { return "ds_" + id.toString().replace("-", ""); }
}
