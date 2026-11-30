package dev.finedata.connectors.internal;

import com.microsoft.sqlserver.jdbc.SQLServerDataSource;
import dev.finedata.connectors.Connector;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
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
        var sql = "SELECT TOP (" + limit + ") " + String.join(", ", expressions) + " FROM " + table;
        return keys.isEmpty() ? sql : sql + " ORDER BY " + String.join(", ", keys.stream().map(this::quote).toList());
    }

    @Override
    public String quote(String identifier) { return "[" + identifier.replace("]", "]]") + "]"; }
}
