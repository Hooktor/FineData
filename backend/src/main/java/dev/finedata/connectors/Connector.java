package dev.finedata.connectors;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;

public interface Connector {
    String engine();
    Connection open(ConnectionConfig config) throws SQLException;
    String quote(String identifier);

    default String previewSql(String table, List<String> expressions, List<String> keys, int limit) {
        return "SELECT " + String.join(", ", expressions) + " FROM " + table + orderBy(keys) + " LIMIT " + limit;
    }

    default String orderBy(List<String> keys) {
        return keys.isEmpty() ? "" : " ORDER BY " + String.join(", ", keys.stream().map(this::quote).toList());
    }

    default String metadataSchema(Table table) { return table.schema(); }
    default String displayedSchema(String catalog, String schema) { return schema; }
    default boolean visibleSchema(String schema) { return schema != null; }
    default boolean validDatabase(String database) { return true; }
    default String authenticationAdvice() { return "Vérifiez le compte de lecture et le mot de passe."; }
    default Column exportColumn(Column column) { return column; }
    default String scanColumn(Column column) { return quote(column.name()); }
    default String previewColumn(Column column) { return quote(column.name()); }
    default void prepareScan(Connection connection) throws SQLException { connection.setReadOnly(true); }

    default String diagnosticCode(SQLException failure) {
        return switch (java.util.Objects.toString(failure.getSQLState(), "")) {
            case "28000", "28P01" -> "AUTHENTICATION_REJECTED";
            case "3D000" -> "DATABASE_REJECTED";
            default -> "JDBC_CONNECTION_FAILED";
        };
    }

    record ConnectionConfig(String engine, String host, int port, String database, String username,
                            String password, boolean tlsEnabled, boolean trustServerCertificate, int timeoutSeconds) {
        @Override
        public String toString() { return "ConnectionConfig[" + engine + "]"; }
    }

    record ForeignKey(String name, int position, String column, String referencedCatalog, String referencedSchema,
                      String referencedTable, String referencedColumn) {}
    record Table(String id, String catalog, String schema, String name, String type, List<String> primaryKey,
                 List<ForeignKey> foreignKeys) {
        public Table(String id, String catalog, String schema, String name, String type, List<String> primaryKey) {
            this(id, catalog, schema, name, type, primaryKey, List.of());
        }
    }
    record Column(String name, String sourceType, int jdbcType, boolean nullable, Integer precision,
                  Integer scale, int ordinal) {
        public Column as(int type, Integer precision, Integer scale) {
            return new Column(name, sourceType, type, nullable, precision, scale, ordinal);
        }

        public Column as(int type) { return as(type, precision, scale); }
    }
    record ResultRows(List<Column> columns, List<List<Object>> rows, boolean truncated, String nextCursor) {}
}
