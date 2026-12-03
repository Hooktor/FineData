package dev.finedata.catalog.internal;

import java.util.regex.Pattern;

final class IcebergTimeTravelSql {
    private static final String STRING_LITERAL = "'(?:''|[^'])*+'";
    private static final Pattern TABLE_PERIOD_OR_OPAQUE_TOKEN = Pattern.compile(
            "(?<![\\w.$\"])(?:iceberg|\"iceberg\")\\s*\\.\\s*(?:finedata_iceberg|\"finedata_iceberg\")"
            + "\\s*\\.\\s*(?:it_[0-9a-f]{32}|\"it_[0-9a-f]{32}\")"
            + "(?<period>\\s+FOR\\s+(?:VERSION\\s+AS\\s+OF\\s+[0-9]++(?![\\w.$])"
            + "|TIMESTAMP\\s+AS\\s+OF\\s+TIMESTAMP\\s+" + STRING_LITERAL + "))"
            + "|--[^\\r\\n]*|/\\*(?s:.*?)(?:\\*/|\\z)"
            + "|'(?:''|[^'])*+(?:'|\\z)|\"(?:\"\"|[^\"])*+(?:\"|\\z)",
            Pattern.CASE_INSENSITIVE);

    private IcebergTimeTravelSql() {}

    static String forValidation(String sql) {
        // JSqlParser validates the full statement after removing only recognized table periods.
        // Trino receives the original statement and enforces its own grammar and access rules.
        var matcher = TABLE_PERIOD_OR_OPAQUE_TOKEN.matcher(sql);
        var normalized = new StringBuilder(sql.length());
        int copiedThrough = 0;
        while (matcher.find()) {
            int periodStart = matcher.start("period");
            if (periodStart >= 0) {
                normalized.append(sql, copiedThrough, periodStart).append(' ');
                copiedThrough = matcher.end("period");
            }
        }
        if (copiedThrough == 0) return sql;
        return normalized.append(sql, copiedThrough, sql.length()).toString();
    }
}
