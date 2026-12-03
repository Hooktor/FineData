package dev.finedata.catalog.internal;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
class TrinoAccess {
    private final String url;

    TrinoAccess(@Value("${finedata.trino-url:jdbc:trino://trino:8080/lake/finedata}") String url) {
        this.url = url;
    }

    Connection publication() throws SQLException {
        return DriverManager.getConnection(url, "finedata-publisher", null);
    }

    Connection icebergWriter() throws SQLException {
        return DriverManager.getConnection(url, "finedata-iceberg", null);
    }

    Connection query() throws SQLException {
        return DriverManager.getConnection(url, "finedata-explorer", null);
    }
}
