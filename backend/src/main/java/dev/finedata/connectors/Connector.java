package dev.finedata.connectors;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;

public interface Connector {
    String engine();
    Connection open(ConnectionConfig config) throws SQLException;
    String previewSql(String qualifiedTable, List<String> expressions, List<String> keys, int limit);
    String quote(String identifier);

    record ConnectionConfig(String engine, String host, int port, String database, String username,
                            String password, boolean tlsEnabled, boolean trustServerCertificate, int timeoutSeconds) {
        @Override
        public String toString() { return "ConnectionConfig[" + engine + "]"; }
    }

    record Table(String id, String catalog, String schema, String name, String type, List<String> primaryKey) {}
    record Column(String name, String sourceType, int jdbcType, boolean nullable, Integer precision,
                  Integer scale, int ordinal) {}
    record ResultRows(List<Column> columns, List<List<Object>> rows, boolean truncated, String nextCursor) {}
}
