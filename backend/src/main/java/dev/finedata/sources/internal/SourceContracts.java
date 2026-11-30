package dev.finedata.sources.internal;

import dev.finedata.connectors.Connector.ConnectionConfig;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

final class SourceContracts {
    private SourceContracts() {}

    record Input(@Pattern(regexp = "sqlserver|postgresql|mysql") @NotBlank String engine,
                 @NotBlank @Size(max = 128) String name,
                 @NotBlank @Size(max = 253) @Pattern(regexp = "[a-zA-Z0-9][a-zA-Z0-9.-]*") String host,
                 @NotNull @Min(1) @Max(65535) Integer port,
                 @NotBlank @Size(max = 128) String database,
                 @NotBlank @Size(max = 128) String username,
                 @NotEmpty @Size(max = 1024) String password,
                 Boolean tlsEnabled, Boolean trustServerCertificate,
                 @Min(1) @Max(60) Integer timeoutSeconds) {

        ConnectionConfig config() {
            return new ConnectionConfig(engine, host.toLowerCase(java.util.Locale.ROOT), port, database, username, password,
                    tlsEnabled == null || tlsEnabled, Boolean.TRUE.equals(trustServerCertificate),
                    timeoutSeconds == null ? 30 : timeoutSeconds);
        }

        @Override
        public String toString() { return "SourceInput[" + engine + "]"; }
    }

    record Save(@Valid @NotNull Input configuration, @NotNull UUID testId) {}
    enum Status { CONNECTED, FAILED, UNTESTED, TESTING }
    record Source(UUID id, String engine, String name, String host, int port, String database, String username,
                  Status status, boolean tlsEnabled, boolean trustServerCertificate, int timeoutSeconds,
                  Instant lastTestAt, String lastTestMessage, Instant createdAt) {
        static Source from(SourceRow row, boolean testing) {
            return new Source(row.id, row.engine, row.name, row.host, row.port, row.databaseName, row.username,
                    testing ? Status.TESTING : row.status, row.tlsEnabled, row.trustServerCertificate,
                    row.timeoutSeconds, row.lastTestAt, row.lastTestMessage, row.createdAt);
        }
    }

    record Listing<T>(List<T> items, int page, int size, long total) {}
}
