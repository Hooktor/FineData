package dev.finedata.ingestion.internal;

import static dev.finedata.ingestion.internal.Ingestion.*;
import static org.apache.parquet.schema.PrimitiveType.PrimitiveTypeName.*;

import dev.finedata.connectors.Connector.Column;
import dev.finedata.connectors.Connector.Table;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.apache.parquet.example.data.Group;
import org.apache.parquet.io.api.Binary;
import org.apache.parquet.schema.LogicalTypeAnnotation;
import org.apache.parquet.schema.MessageType;
import org.apache.parquet.schema.Types;

final class ExportSchema {
    enum Kind { TEXT, INT, LONG, DECIMAL, FLOAT, DOUBLE, BOOLEAN, DATE, TIME, TIMESTAMP, BINARY }
    record Binding(int index, Column column, Field output, Kind input, Kind kind) {}
    final List<Binding> columns;
    final List<Binding> partitions;

    ExportSchema(Request request, Table table, List<Column> available) {
        var bindings = new ArrayList<Binding>();
        var names = new HashSet<String>();
        for (int i = 0; i < available.size(); i++) {
            var column = available.get(i);
            var policy = request.columns().get(i).policy();
            boolean partition = request.partitionBy().contains(column.name());
            if ((partition || table.primaryKey().contains(column.name()))
                    && policy != Policy.NONE && policy != Policy.HASH) {
                throw invalid("Une clé ou partition exige la valeur d’origine ou un HMAC.");
            }
            if (policy == Policy.EXCLUDE) continue;
            var input = kind(column);
            if ((policy == Policy.FULL_MASK || policy == Policy.PARTIAL_MASK) && input != Kind.TEXT) {
                throw invalid("Le masquage total ou partiel exige une colonne texte.");
            }
            if (partition && policy != Policy.HASH && input != Kind.DATE) {
                throw invalid("Pour les chemins de partition, utilisez une date publique ou une valeur protégée par HMAC.");
            }
            var kind = switch (policy) {
                case FULL_MASK, PARTIAL_MASK, HASH -> Kind.TEXT;
                default -> input;
            };
            var name = column.name().toLowerCase(Locale.ROOT);
            if (!name.matches("[a-z][a-z0-9_]*") || name.startsWith("fd_encoded_")) {
                name = "fd_encoded_" + HexFormat.of().formatHex(column.name().getBytes(StandardCharsets.UTF_8));
            }
            if (!names.add(name)) throw invalid("Noms de sortie en collision après normalisation.");
            if (kind == Kind.DECIMAL && (column.precision() == null || column.scale() == null
                    || column.precision() < 1 || column.precision() > 38 || column.scale() < 0
                    || column.scale() > column.precision())) {
                throw invalid("Précision ou échelle décimale non prise en charge.");
            }
            var field = new Field(column.name(), name, kind.name(), kind == Kind.DECIMAL ? column.precision() : null,
                    kind == Kind.DECIMAL ? column.scale() : null, column.nullable() || policy == Policy.NULLIFY,
                    policy, partition);
            bindings.add(new Binding(i + 1, column, field, input, kind));
        }
        columns = List.copyOf(bindings);
        partitions = request.partitionBy().stream().map(name -> columns.stream()
                .filter(column -> column.column().name().equals(name)).findFirst().orElseThrow()).toList();
        if (columns.stream().allMatch(column -> column.output().partition())) {
            throw invalid("Sélectionnez au moins une colonne hors partition.");
        }
    }

    static Kind kind(Column column) {
        return switch (column.jdbcType()) {
            case java.sql.Types.CHAR, java.sql.Types.NCHAR, java.sql.Types.VARCHAR, java.sql.Types.NVARCHAR,
                 java.sql.Types.LONGVARCHAR, java.sql.Types.LONGNVARCHAR, java.sql.Types.CLOB,
                 java.sql.Types.NCLOB -> Kind.TEXT;
            case java.sql.Types.TINYINT, java.sql.Types.SMALLINT, java.sql.Types.INTEGER -> Kind.INT;
            case java.sql.Types.BIGINT -> Kind.LONG;
            case java.sql.Types.NUMERIC, java.sql.Types.DECIMAL -> Kind.DECIMAL;
            case java.sql.Types.REAL -> Kind.FLOAT;
            case java.sql.Types.FLOAT, java.sql.Types.DOUBLE -> Kind.DOUBLE;
            case java.sql.Types.BIT, java.sql.Types.BOOLEAN -> Kind.BOOLEAN;
            case java.sql.Types.DATE -> Kind.DATE;
            case java.sql.Types.TIME -> Kind.TIME;
            case java.sql.Types.TIMESTAMP, java.sql.Types.TIMESTAMP_WITH_TIMEZONE -> Kind.TIMESTAMP;
            case java.sql.Types.BINARY, java.sql.Types.VARBINARY, java.sql.Types.LONGVARBINARY,
                 java.sql.Types.BLOB -> Kind.BINARY;
            default -> throw invalid("Type SQL non pris en charge pour l’export : " + column.sourceType());
        };
    }

    static Object read(ResultSet rows, Binding binding) throws SQLException {
        if (binding.output().policy() == Policy.NULLIFY) return null;
        int index = binding.index();
        try {
            return switch (binding.input()) {
                case TEXT -> readText(rows, index);
                case BINARY -> {
                    try (var stream = rows.getBinaryStream(index)) {
                        if (stream == null) yield null;
                        byte[] value = stream.readNBytes(1024 * 1024 + 1);
                        if (value.length > 1024 * 1024) throw invalid("Une valeur binaire dépasse 1 Mio.");
                        yield value;
                    }
                }
                case INT -> rows.getObject(index, Integer.class);
                case LONG -> rows.getObject(index, Long.class);
                case FLOAT -> rows.getObject(index, Float.class);
                case DOUBLE -> rows.getObject(index, Double.class);
                case BOOLEAN -> rows.getObject(index, Boolean.class);
                case DECIMAL -> rows.getBigDecimal(index);
                case DATE -> rows.getObject(index, LocalDate.class);
                case TIME -> rows.getObject(index, LocalTime.class);
                case TIMESTAMP -> {
                    if (binding.column().jdbcType() != java.sql.Types.TIMESTAMP_WITH_TIMEZONE) {
                        yield rows.getObject(index, LocalDateTime.class);
                    }
                    var instant = rows.getObject(index, OffsetDateTime.class);
                    yield instant == null ? null : instant.withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime();
                }
            };
        } catch (IOException error) {
            throw new SQLException("Source value stream closed", error);
        }
    }

    private static String readText(ResultSet rows, int index) throws SQLException, IOException {
        try (var reader = rows.getCharacterStream(index)) {
            if (reader == null) return null;
            var value = new StringBuilder();
            char[] buffer = new char[4096];
            for (int n; (n = reader.read(buffer)) >= 0;) {
                value.append(buffer, 0, n);
                if (value.length() > 262144) throw invalid("Une valeur texte dépasse 262 144 unités UTF-16.");
            }
            return value.toString();
        }
    }

    List<Binding> fileColumns() { return columns.stream().filter(column -> !column.output().partition()).toList(); }

    MessageType parquet() {
        var type = Types.buildMessage();
        for (var column : fileColumns()) {
            var primitive = switch (column.kind()) {
                case INT, DATE -> INT32;
                case LONG, TIME, TIMESTAMP -> INT64;
                case FLOAT -> FLOAT;
                case DOUBLE -> DOUBLE;
                case BOOLEAN -> BOOLEAN;
                case TEXT, DECIMAL, BINARY -> BINARY;
            };
            var field = column.output();
            var builder = type.optional(primitive);
            switch (column.kind()) {
                case TEXT -> builder.as(LogicalTypeAnnotation.stringType());
                case DECIMAL -> builder.as(LogicalTypeAnnotation.decimalType(field.scale(), field.precision()));
                case DATE -> builder.as(LogicalTypeAnnotation.dateType());
                case TIME -> builder.as(LogicalTypeAnnotation.timeType(false, LogicalTypeAnnotation.TimeUnit.NANOS));
                case TIMESTAMP -> builder.as(LogicalTypeAnnotation.timestampType(false, LogicalTypeAnnotation.TimeUnit.NANOS));
                default -> { }
            }
            builder.named(field.name());
        }
        return type.named("finedata");
    }

    static void append(Group row, Binding column, Object value) {
        if (value == null) return;
        String name = column.output().name();
        switch (column.kind()) {
            case TEXT -> row.add(name, (String) value);
            case INT -> row.add(name, (Integer) value);
            case LONG -> row.add(name, (Long) value);
            case FLOAT -> row.add(name, (Float) value);
            case DOUBLE -> row.add(name, (Double) value);
            case BOOLEAN -> row.add(name, (Boolean) value);
            case DATE -> row.add(name, Math.toIntExact(((LocalDate) value).toEpochDay()));
            case TIME -> row.add(name, ((LocalTime) value).toNanoOfDay());
            case TIMESTAMP -> row.add(name, ChronoUnit.NANOS.between(LocalDateTime.ofEpochSecond(0, 0, ZoneOffset.UTC), (LocalDateTime) value));
            case DECIMAL -> row.add(name, Binary.fromConstantByteArray(((BigDecimal) value)
                    .setScale(column.output().scale()).unscaledValue().toByteArray()));
            case BINARY -> row.add(name, Binary.fromConstantByteArray((byte[]) value));
        }
    }

    static String text(Object value) {
        return switch (value) {
            case null -> null;
            case BigDecimal decimal -> decimal.toPlainString();
            case byte[] bytes -> Base64.getEncoder().encodeToString(bytes);
            default -> value.toString();
        };
    }
}
