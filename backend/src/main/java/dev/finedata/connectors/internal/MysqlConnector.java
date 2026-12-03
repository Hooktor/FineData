package dev.finedata.connectors.internal;

import com.mysql.cj.jdbc.MysqlDataSource;
import dev.finedata.connectors.Connector;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Types;
import java.util.Locale;
import org.springframework.stereotype.Component;

@Component
class MysqlConnector implements Connector {
    @Override
    public String engine() { return "mysql"; }

    @Override
    public Connection open(ConnectionConfig config) throws SQLException {
        var source = new MysqlDataSource();
        // The manager validates the destination and the database name before opening JDBC.
        source.setURL("jdbc:mysql://" + config.host() + ":" + config.port() + "/" + config.database()
                + "?connectionTimeZone=%2B00%3A00");
        source.setUser(config.username());
        source.setPassword(config.password());
        source.setConnectTimeout(config.timeoutSeconds() * 1000);
        source.setSocketTimeout(config.timeoutSeconds() * 1000);
        source.setSslMode(!config.tlsEnabled() ? "DISABLED" : config.trustServerCertificate() ? "REQUIRED" : "VERIFY_IDENTITY");
        source.setDatabaseTerm("CATALOG");
        source.setUseCursorFetch(true);
        source.setUseServerPrepStmts(true);
        source.setTinyInt1isBit(false);
        source.setForceConnectionTimeZoneToSession(true);
        source.setPreserveInstants(true);
        source.setZeroDateTimeBehavior("EXCEPTION");
        return source.getConnection();
    }

    @Override
    public String quote(String identifier) { return "`" + identifier.replace("`", "``") + "`"; }

    @Override
    public String displayedSchema(String catalog, String schema) { return catalog; }

    @Override
    public String metadataSchema(Table table) { return null; }

    @Override
    public boolean validDatabase(String database) { return database.matches("[a-zA-Z0-9_$-]{1,64}"); }

    @Override
    public String diagnosticCode(SQLException failure) {
        return failure.getErrorCode() == 1049 ? "DATABASE_REJECTED" : Connector.super.diagnosticCode(failure);
    }

    @Override
    public Column exportColumn(Column column) {
        return switch (column.sourceType().toUpperCase(Locale.ROOT)) {
            case "INT UNSIGNED", "INTEGER UNSIGNED" -> column.as(Types.BIGINT);
            case "BIGINT UNSIGNED" -> column.as(Types.DECIMAL, 20, 0);
            case "TIMESTAMP" -> column.as(Types.TIMESTAMP_WITH_TIMEZONE);
            case "ENUM", "JSON" -> column.as(Types.VARCHAR);
            case "TIME", "YEAR", "SET", "GEOMETRY" -> column.as(Types.OTHER);
            case "BIT" -> Integer.valueOf(1).equals(column.precision()) ? column.as(Types.BOOLEAN) : column.as(Types.VARBINARY);
            default -> column;
        };
    }

    @Override
    public String scanColumn(Column column) {
        String name = quote(column.name());
        // Connector/J cannot expose a multi-bit BIT value through getBinaryStream.
        return column.jdbcType() == Types.VARBINARY && column.sourceType().equalsIgnoreCase("BIT")
                ? "CAST(" + name + " AS BINARY)" : name;
    }

    @Override
    public String previewColumn(Column column) {
        String name = quote(column.name());
        return switch (column.jdbcType()) {
            case Types.CHAR, Types.VARCHAR, Types.LONGVARCHAR -> "LEFT(" + name + ", 4000)";
            case Types.BINARY, Types.VARBINARY, Types.LONGVARBINARY, Types.BLOB -> "SUBSTRING(" + name + ", 1, 128)";
            default -> name;
        };
    }
}
