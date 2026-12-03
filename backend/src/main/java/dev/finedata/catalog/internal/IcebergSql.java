package dev.finedata.catalog.internal;

import static dev.finedata.catalog.internal.CatalogStore.fail;
import static dev.finedata.catalog.internal.IcebergData.*;
import static dev.finedata.catalog.internal.Publication.identifier;
import static dev.finedata.catalog.internal.Publication.literal;

import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;

final class IcebergSql {
    static final String SCHEMA = "iceberg.finedata_iceberg";
    static final String BASE = "s3a://finedata-iceberg/tables/";

    static String table(UUID id) { return SCHEMA + "." + technicalName(id); }
    static String location(UUID id) { return BASE + technicalName(id); }
    static String metadata(UUID id, String suffix) { return SCHEMA + ".\"" + technicalName(id) + "$" + suffix + "\""; }
    static String onSnapshot(UUID id, long snapshot) { return table(id) + " FOR VERSION AS OF " + snapshot; }
    static String source(CatalogData.Dataset dataset) { return "lake.finedata." + CatalogData.table(dataset.id()); }

    static String create(Table table, CatalogData.Dataset source) {
        var columns = source.fields().stream().map(field -> {
            String name = identifier(field.name());
            return field.type().equals("TIMESTAMP") ? "CAST(" + name + " AS timestamp(6)) AS " + name : name;
        }).collect(Collectors.joining(", "));
        return "CREATE TABLE " + table(table.id()) + " WITH (format='PARQUET', format_version=2, gc_enabled=false, location="
                + literal(location(table.id())) + partition(table.partition(), source.fields()) + ") AS SELECT "
                + columns + " FROM " + source(source);
    }

    static String partition(Partition partition, List<CatalogData.Field> fields) {
        if (partition == null) return "";
        var field = fields.stream().filter(item -> item.sourceName().equals(partition.column())).findFirst()
                .orElseThrow(() -> invalid("Colonne de partition absente de l’export."));
        if (!"NONE".equals(field.policy())) throw invalid("Une colonne protégée ne peut pas servir de partition.");
        var column = identifier(field.name());
        var expression = switch (partition.transform()) {
            case IDENTITY -> column;
            case DAY, MONTH -> {
                if (!List.of("DATE", "TIMESTAMP").contains(field.type())) {
                    throw invalid("Les partitions jour et mois requièrent une date ou un horodatage.");
                }
                yield partition.transform().name().toLowerCase(java.util.Locale.ROOT) + "(" + column + ")";
            }
        };
        return ", partitioning=ARRAY[" + literal(expression) + "]";
    }

    static void checkCompatible(CatalogData.Dataset original, CatalogData.Dataset addition) {
        if (!original.sourceId().equals(addition.sourceId())) throw invalid("Le lot doit provenir de la même connexion.");
        var a = original.fields().stream().collect(Collectors.toMap(CatalogData.Field::name, IcebergSql::fieldSignature));
        var b = addition.fields().stream().collect(Collectors.toMap(CatalogData.Field::name, IcebergSql::fieldSignature));
        var protectedA = original.selections().stream().collect(Collectors.toMap(CatalogData.Selection::name, CatalogData.Selection::policy));
        var protectedB = addition.selections().stream().collect(Collectors.toMap(CatalogData.Selection::name, CatalogData.Selection::policy));
        if (!a.equals(b) || !protectedA.equals(protectedB)) {
            throw invalid("Le schéma typé ou les politiques de protection diffèrent de la table Iceberg.");
        }
    }

    private static String fieldSignature(CatalogData.Field field) {
        return Publication.type(field) + ":" + field.nullable() + ":" + field.policy() + ":" + field.sourceName();
    }

    static String columns(List<CatalogData.Field> fields) {
        return fields.stream().map(field -> identifier(field.name())).collect(Collectors.joining(", "));
    }

    static String append(UUID id, CatalogData.Dataset dataset) {
        var fields = columns(dataset.fields());
        return "INSERT INTO " + table(id) + " (" + fields + ") SELECT " + fields + " FROM " + source(dataset);
    }

    static String multiset(UUID id, long snapshot, Long baseline, CatalogData.Dataset dataset) {
        var projection = "SELECT " + columns(dataset.fields()) + " FROM ";
        String previous = baseline == null ? "" : projection + onSnapshot(id, baseline) + " UNION ALL ";
        return "WITH expected AS (" + previous + projection + source(dataset)
                + "), actual AS (" + projection + onSnapshot(id, snapshot)
                + "), missing AS (SELECT * FROM expected EXCEPT ALL SELECT * FROM actual)"
                + ", extra AS (SELECT * FROM actual EXCEPT ALL SELECT * FROM expected)"
                + " SELECT (SELECT count(*) FROM missing) + (SELECT count(*) FROM extra)";
    }

    static String type(ColumnType type) {
        return type == ColumnType.DECIMAL ? "DECIMAL(18,2)" : type.name();
    }

    static long parseSnapshot(String value) {
        if (value == null || !value.matches("[0-9]{1,19}")) throw invalid("Identifiant de snapshot invalide.");
        try { return Long.parseLong(value); }
        catch (NumberFormatException error) { throw invalid("Identifiant de snapshot invalide."); }
    }

    static RuntimeException invalid(String message) { return fail(HttpStatus.UNPROCESSABLE_ENTITY, "ICEBERG_VALIDATION", message); }

    private IcebergSql() {}
}
