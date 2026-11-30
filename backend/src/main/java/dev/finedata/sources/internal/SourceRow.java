package dev.finedata.sources.internal;

import dev.finedata.connectors.Connector.ConnectionConfig;
import dev.finedata.sources.internal.SourceContracts.Status;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "source_connection")
class SourceRow {
    @Id UUID id;
    String name;
    String engine;
    String host;
    int port;
    @Column(name = "database_name") String databaseName;
    String username;
    byte[] encryptedPassword;
    boolean tlsEnabled;
    boolean trustServerCertificate;
    int timeoutSeconds;
    Instant createdAt;
    Instant lastTestAt;
    String lastTestMessage;
    @Enumerated(EnumType.STRING) Status status;
    @Version Long version;

    protected SourceRow() {}

    SourceRow(UUID id, Instant createdAt) {
        this.id = id;
        this.createdAt = createdAt;
    }

    ConnectionConfig config(SecretCipher cipher) {
        return new ConnectionConfig(engine, host, port, databaseName, username, cipher.decrypt(id, encryptedPassword),
                tlsEnabled, trustServerCertificate, timeoutSeconds);
    }

    void replace(String label, ConnectionConfig config, byte[] ciphertext, Instant testedAt) {
        name = label;
        engine = config.engine();
        host = config.host();
        port = config.port();
        databaseName = config.database();
        username = config.username();
        encryptedPassword = ciphertext;
        tlsEnabled = config.tlsEnabled();
        trustServerCertificate = config.trustServerCertificate();
        timeoutSeconds = config.timeoutSeconds();
        lastTestAt = testedAt;
        lastTestMessage = "Connexion vérifiée.";
        status = Status.CONNECTED;
    }
}
