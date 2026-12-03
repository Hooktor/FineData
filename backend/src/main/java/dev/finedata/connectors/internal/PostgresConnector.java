package dev.finedata.connectors.internal;

import dev.finedata.connectors.Connector;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Types;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.stereotype.Component;

@Component
class PostgresConnector implements Connector {
    @Override
    public String engine() { return "postgresql"; }

    @Override
    public Connection open(ConnectionConfig config) throws SQLException {
        var source = new PGSimpleDataSource();
        source.setServerNames(new String[]{config.host()});
        source.setPortNumbers(new int[]{config.port()});
        source.setDatabaseName(config.database());
        source.setUser(config.username());
        source.setPassword(config.password());
        source.setConnectTimeout(config.timeoutSeconds());
        source.setSocketTimeout(config.timeoutSeconds());
        source.setSslMode(!config.tlsEnabled() ? "disable" : config.trustServerCertificate() ? "require" : "verify-full");
        if (config.tlsEnabled() && !config.trustServerCertificate()) {
            source.setSslfactory("org.postgresql.ssl.DefaultJavaSSLFactory");
        }
        source.setApplicationName("FineData");
        return source.getConnection();
    }

    @Override
    public void prepareScan(Connection connection) throws SQLException {
        connection.setReadOnly(true);
        connection.setAutoCommit(false);
    }

    @Override
    public String quote(String identifier) { return "\"" + identifier.replace("\"", "\"\"") + "\""; }

    @Override
    public boolean visibleSchema(String schema) {
        return schema != null && !schema.startsWith("pg_") && !schema.equals("information_schema");
    }

    @Override
    public Column exportColumn(Column column) {
        return switch (column.sourceType()) {
            case "uuid" -> column.as(Types.VARCHAR);
            case "timestamptz" -> column.as(Types.TIMESTAMP_WITH_TIMEZONE);
            case "int2", "int4", "int8", "numeric", "decimal", "float4", "float8", "bool",
                 "varchar", "text", "bpchar", "date", "timestamp", "bytea" -> column;
            default -> column.as(Types.OTHER);
        };
    }

    @Override
    public String previewColumn(Column column) {
        String name = quote(column.name());
        return switch (column.jdbcType()) {
            case Types.CHAR, Types.VARCHAR, Types.LONGVARCHAR, Types.OTHER -> "left(CAST(" + name + " AS text), 4000)";
            case Types.BINARY, Types.VARBINARY, Types.LONGVARBINARY -> "substring(" + name + " FROM 1 FOR 128)";
            default -> name;
        };
    }
}
