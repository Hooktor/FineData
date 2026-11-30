package dev.finedata.benchmarks.internal;

import static dev.finedata.benchmarks.internal.Benchmark.*;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import tools.jackson.databind.JsonNode;

final class BenchmarkSql {
    static String table(JsonNode dataset) {
        String name = dataset.path("table").asText();
        if (!name.matches("ds_[a-f0-9]{32}")) throw invalid("Table publiée inattendue.");
        return "lake.finedata." + name;
    }

    static String field(JsonNode fields, String source) {
        return identifier(metadata(fields, source).path("name").asText());
    }

    static JsonNode metadata(JsonNode fields, String source) {
        for (var field : fields) if (field.path("source_name").asText().equals(source)) return field;
        throw invalid("Une colonne de référence est absente du schéma publié.");
    }

    static String identifier(String name) {
        return "\"" + name.replace("\"", "\"\"") + "\"";
    }

    static String coverage(JsonNode fields, String reference, String actual) {
        List<String> names = new ArrayList<>();
        fields.forEach(field -> names.add(identifier(field.path("name").asText())));
        String columns = String.join(",", names);
        String fromReference = "SELECT " + columns + " FROM " + reference;
        String fromActual = "SELECT " + columns + " FROM " + actual;
        return "WITH left_diff AS (" + fromReference + " EXCEPT ALL " + fromActual
                + "), right_diff AS (" + fromActual + " EXCEPT ALL " + fromReference
                + ") SELECT (SELECT count(*) FROM left_diff), (SELECT count(*) FROM right_diff)";
    }

    static String masking(JsonNode fields, String table) {
        List<String> invalidValues = new ArrayList<>();
        for (var field : fields) {
            String column = identifier(field.path("name").asText());
            String condition = switch (Policy.valueOf(field.path("policy").asText())) {
                case NULLIFY -> column + " IS NOT NULL";
                case FULL_MASK -> column + " <> '****'";
                case PARTIAL_MASK -> "NOT regexp_like(" + column + ", '(?s)^([*]{4}|.[*]{4}.)$')";
                case HASH -> "NOT regexp_like(" + column + ", '^[a-f0-9]{64}$')";
                case NONE -> null;
                case EXCLUDE -> throw invalid("Une colonne exclue est présente dans le schéma publié.");
            };
            if (condition != null) invalidValues.add(condition);
        }
        return invalidValues.isEmpty() ? null : "SELECT count(*) FROM " + table + " WHERE " + String.join(" OR ", invalidValues);
    }

    static String statement(Request request, Query query, JsonNode fields, String table) {
        return switch (query) {
            case COUNT -> "SELECT count(*) AS row_count FROM " + table;
            case SUM -> {
                var amount = metadata(fields, request.amountColumn());
                if (!List.of("DECIMAL","INT","LONG").contains(amount.path("type").asText())) {
                    throw invalid("La colonne SUM doit avoir un type numérique exact.");
                }
                yield "SELECT sum(" + identifier(amount.path("name").asText()) + ") AS amount_sum FROM " + table;
            }
            case STATUS -> {
                var status = field(fields, request.statusColumn());
                yield "SELECT " + status + ", count(*) AS row_count FROM " + table + " GROUP BY 1 ORDER BY 1 NULLS LAST";
            }
            case PERIOD, PARTITION_FILTER -> {
                var date = metadata(fields, request.dateColumn());
                if (!date.path("type").asText().equals("DATE")) throw invalid("Le filtre de période exige une colonne DATE.");
                var column = identifier(date.path("name").asText());
                var start = "DATE '" + request.periodStart() + "'";
                var filter = query == Query.PERIOD ? column + " >= " + start + " AND " + column + " < DATE '" + request.periodEnd() + "'"
                        : column + " = " + start;
                yield "SELECT count(*) AS row_count FROM " + table + " WHERE " + filter;
            }
            case PROJECTION -> {
                var selected = request.projection().stream().map(name -> field(fields, name)).collect(Collectors.joining(","));
                yield "SELECT " + selected + " FROM " + table + " ORDER BY " + selected + " LIMIT 20";
            }
        };
    }

    private BenchmarkSql() {}
}
