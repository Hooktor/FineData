package dev.finedata.connectors.internal;

import com.microsoft.sqlserver.jdbc.SQLServerDataSource;
import dev.finedata.connectors.Connector;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Types;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

@Component
class SqlServerConnector implements Connector {
    @Override
    public String engine() { return "sqlserver"; }

    @Override
    public Connection open(ConnectionConfig config) throws SQLException {
        var source = new SQLServerDataSource();
        source.setServerName(config.host());
        source.setPortNumber(config.port());
        source.setDatabaseName(config.database());
        source.setUser(config.username());
        source.setPassword(config.password());
        source.setEncrypt(Boolean.toString(config.tlsEnabled()));
        source.setTrustServerCertificate(config.trustServerCertificate());
        source.setLoginTimeout(config.timeoutSeconds());
        source.setSocketTimeout(config.timeoutSeconds() * 1000);
        source.setConnectRetryCount(0);
        source.setResponseBuffering("adaptive");
        source.setApplicationName("FineData");
        return source.getConnection();
    }

    @Override
    public String previewSql(String table, List<String> expressions, List<String> keys, int limit) {
        return "SELECT TOP (" + limit + ") " + String.join(", ", expressions) + " FROM " + table + orderBy(keys);
    }

    @Override
    public boolean visibleSchema(String schema) {
        return schema != null && !Set.of("sys", "INFORMATION_SCHEMA").contains(schema);
    }

    @Override
    public String previewColumn(Column column) {
        String name = quote(column.name());
        return switch (column.jdbcType()) {
            case Types.VARCHAR, Types.NVARCHAR, Types.LONGVARCHAR, Types.LONGNVARCHAR, Types.CLOB, Types.NCLOB, Types.SQLXML ->
                    "CONVERT(nvarchar(4000), " + name + ")";
            case Types.BINARY, Types.VARBINARY, Types.LONGVARBINARY, Types.BLOB ->
                    "CONVERT(varbinary(128), " + name + ")";
            default -> name;
        };
    }

    @Override
    public String authenticationAdvice() { return "Vérifiez le compte SQL Server et le mot de passe."; }

    @Override
    public String diagnosticCode(SQLException failure) {
        return switch (failure.getErrorCode()) {
            case 18456 -> "AUTHENTICATION_REJECTED";
            case 4060 -> "DATABASE_REJECTED";
            default -> Connector.super.diagnosticCode(failure);
        };
    }

    @Override
    public String quote(String identifier) { return "[" + identifier.replace("]", "]]") + "]"; }
}
