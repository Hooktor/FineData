package dev.finedata.connectors;

import dev.finedata.connectors.Connector.*;
import dev.finedata.web.ApiFailure;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.*;
import java.util.*;
import java.util.concurrent.Semaphore;
import java.util.function.Consumer;
import javax.net.ssl.SSLException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

@Service
public class ConnectorManager {
    private final List<Connector> connectors;
    private final ConnectorSettings settings;
    private final Semaphore reads = new Semaphore(4);

    public ConnectorManager(List<Connector> connectors, ConnectorSettings settings) {
        this.connectors = List.copyOf(connectors);
        this.settings = settings;
    }

    public enum Mode { JDBC_BATCH, CDC_STREAMING }
    public record Capability(String engine, String label, int defaultPort, boolean supported, boolean tlsSupported,
                             List<Mode> modes) {}
    public record Progress(String name, String status, String message, Long durationMs) {}
    public record Outcome(boolean succeeded, String version, String code, String message) {}

    public List<Capability> capabilities() {
        return List.of(capability("sqlserver", "Microsoft SQL Server", 1433),
                capability("postgresql", "PostgreSQL", 5432), capability("mysql", "MySQL", 3306));
    }

    private Capability capability(String engine, String label, int port) {
        boolean supported = connectors.stream().anyMatch(connector -> engine.equals(connector.engine()));
        return new Capability(engine, label, port, supported, supported, supported ? List.of(Mode.JDBC_BATCH) : List.of());
    }

    public void validate(ConnectionConfig config) {
        var dialect = connector(config);
        if (!settings.allowedTargets().contains(config.host().toLowerCase(Locale.ROOT) + ":" + config.port())) {
            throw new ApiFailure(HttpStatus.UNPROCESSABLE_ENTITY, "TARGET_DENIED", "Hôte et port absents de la liste autorisée.");
        }
        if (!config.tlsEnabled() && config.trustServerCertificate()) {
            throw new ApiFailure(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_TLS", "La dérogation de certificat nécessite TLS.");
        }
        if (!dialect.validDatabase(config.database())) {
            throw new ApiFailure(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_DATABASE", "Le nom de la base n’est pas pris en charge.");
        }
    }

    private Connector connector(ConnectionConfig config) {
        return connectors.stream().filter(c -> c.engine().equals(config.engine())).findFirst().orElseThrow(() ->
                new ApiFailure(HttpStatus.UNPROCESSABLE_ENTITY, "ENGINE_UNAVAILABLE", "Ce moteur n’est pas disponible."));
    }

    public Outcome diagnose(ConnectionConfig config, Consumer<Progress> observer) {
        validate(config);
        var dialect = connector(config);
        long networkStart = System.nanoTime();
        observer.accept(new Progress("NETWORK", "RUNNING", "Ouverture d’une connexion TCP.", null));
        try (var socket = new Socket()) {
            socket.connect(new InetSocketAddress(config.host(), config.port()), Math.min(config.timeoutSeconds(), 5) * 1000);
            observer.accept(new Progress("NETWORK", "PASSED", "Le serveur répond sur le port configuré.", elapsed(networkStart)));
        } catch (java.io.IOException error) {
            observer.accept(new Progress("NETWORK", "FAILED", "Hôte ou port inaccessible.", elapsed(networkStart)));
            return new Outcome(false, null, "NETWORK_UNREACHABLE", "Vérifiez l’hôte, le port et l’état du serveur.");
        }
        if (Thread.currentThread().isInterrupted()) {
            return new Outcome(false, null, "CANCELLED", "Diagnostic annulé.");
        }
        observer.accept(new Progress("TLS", config.tlsEnabled() ? "NOT_ISOLABLE" : "SKIPPED",
                config.tlsEnabled() ? "La négociation est intégrée à l’ouverture JDBC." : "TLS n’est pas exigé.", null));
        observer.accept(new Progress("AUTHENTICATION", "NOT_ISOLABLE", "Le pilote ouvre la session et sélectionne la base ensemble.", null));
        long databaseStart = System.nanoTime();
        observer.accept(new Progress("DATABASE", "RUNNING", "Ouverture JDBC et vérification de la base.", null));
        try (var connection = dialect.open(config); var statement = connection.createStatement()) {
            statement.setQueryTimeout(config.timeoutSeconds());
            try (var result = statement.executeQuery("SELECT 1")) {
                if (!result.next() || result.getInt(1) != 1) {
                    throw new SQLException("Unexpected connectivity result");
                }
            }
            observer.accept(new Progress("AUTHENTICATION", "PASSED", "La session JDBC authentifiée est ouverte.", null));
            if (config.tlsEnabled()) {
                observer.accept(new Progress("TLS", "PASSED", config.trustServerCertificate()
                        ? "Chiffrement exigé avec validation du certificat désactivée."
                        : "Chiffrement et validation du certificat exigés par le pilote.", null));
            }
            observer.accept(new Progress("DATABASE", "PASSED", "La base a répondu à SELECT 1.", elapsed(databaseStart)));
            return new Outcome(true, connection.getMetaData().getDatabaseProductVersion(), null, "Connexion vérifiée.");
        } catch (SQLException error) {
            String code = isTls(error) ? "TLS_REJECTED" : dialect.diagnosticCode(error);
            String advice = switch (code) {
                case "AUTHENTICATION_REJECTED" -> dialect.authenticationAdvice();
                case "DATABASE_REJECTED" -> "Vérifiez le nom de la base et les droits du compte.";
                case "TLS_REJECTED" -> "Vérifiez la chaîne de confiance et le nom du certificat du serveur.";
                default -> "Vérifiez les paramètres TLS, les droits et la disponibilité de la base.";
            };
            if (code.equals("AUTHENTICATION_REJECTED") || code.equals("TLS_REJECTED")) {
                var step = code.startsWith("TLS") ? "TLS" : "AUTHENTICATION";
                observer.accept(new Progress(step, "FAILED", advice, null));
                observer.accept(new Progress("DATABASE", "SKIPPED", "La base n’a pas pu être vérifiée.", null));
            } else {
                observer.accept(new Progress("DATABASE", "FAILED", advice, elapsed(databaseStart)));
            }
            return new Outcome(false, null, code, advice);
        }
    }

    private boolean isTls(SQLException error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof SSLException || cause instanceof java.security.cert.CertificateException) {
                return true;
            }
        }
        return false;
    }

    private long elapsed(long from) { return (System.nanoTime() - from) / 1_000_000; }

    public List<String> schemas(ConnectionConfig config) {
        return tables(config).stream().map(Table::schema).distinct().sorted().toList();
    }

    public List<Table> tables(ConnectionConfig config) {
        return withConnection(config, connection -> tables(connection, connector(config)));
    }

    public Table table(ConnectionConfig config, String id) {
        var dialect = connector(config);
        return withConnection(config, connection -> {
            var table = withKeys(connection, dialect, findTable(connection, dialect, id));
            return new Table(table.id(), table.catalog(), table.schema(), table.name(), table.type(),
                    table.primaryKey(), foreignKeys(connection, dialect, table));
        });
    }

    public List<Column> columns(ConnectionConfig config, String id) {
        var dialect = connector(config);
        return withConnection(config, connection -> columns(connection, dialect, findTable(connection, dialect, id)));
    }

    @FunctionalInterface
    public interface Projection<T> {
        T read(Table table, List<Column> columns, ResultSet rows) throws SQLException;
    }

    public <T> T scan(ConnectionConfig config, String id, List<String> names, int fetchSize,
                      int limit, List<String> orderColumns, Projection<T> projection) {
        var dialect = connector(config);
        return withConnection(config, connection -> {
            var table = withKeys(connection, dialect, findTable(connection, dialect, id));
            var available = new HashMap<String, Column>();
            columns(connection, dialect, table).forEach(column -> available.put(column.name(), column));
            if (names.isEmpty() || !available.keySet().containsAll(names) || !names.containsAll(orderColumns)) {
                throw new ApiFailure(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_PROJECTION",
                        "Une colonne demandée est absente de la table.");
            }
            var selected = names.stream().map(available::get).toList();
            var expressions = selected.stream().map(dialect::scanColumn).toList();
            var qualified = dialect.quote(table.schema()) + "." + dialect.quote(table.name());
            var sql = limit > 0 ? dialect.previewSql(qualified, expressions, table.primaryKey(), limit)
                    : "SELECT " + String.join(", ", expressions) + " FROM " + qualified + dialect.orderBy(orderColumns);
            dialect.prepareScan(connection);
            try (var statement = connection.prepareStatement(sql, ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_READ_ONLY)) {
                statement.setFetchSize(fetchSize);
                statement.setQueryTimeout(limit > 0 ? config.timeoutSeconds() : 600);
                try (var rows = statement.executeQuery()) {
                    return projection.read(table, selected, rows);
                }
            }
        });
    }

    public ResultRows preview(ConnectionConfig config, String id, int limit) {
        int requested = Math.min(limit, settings.previewLimit());
        var dialect = connector(config);
        return withConnection(config, connection -> {
            Table table = withKeys(connection, dialect, findTable(connection, dialect, id));
            List<Column> columns = columns(connection, dialect, table);
            if (columns.isEmpty()) {
                throw new ApiFailure(HttpStatus.NOT_FOUND, "NO_VISIBLE_COLUMNS", "Aucune colonne n’est accessible.");
            }
            int rowLimit = Math.min(requested, Math.max(1, 2048 / columns.size()));
            String name = dialect.quote(table.schema()) + "." + dialect.quote(table.name());
            var expressions = columns.stream().map(dialect::previewColumn).toList();
            connection.setReadOnly(true);
            try (var statement = connection.createStatement()) {
                statement.setQueryTimeout(config.timeoutSeconds());
                try (var results = statement.executeQuery(dialect.previewSql(name, expressions, table.primaryKey(), rowLimit + 1))) {
                    var rows = new ArrayList<List<Object>>();
                    while (rows.size() < rowLimit && results.next()) {
                        var row = new ArrayList<>();
                        for (int i = 1; i <= columns.size(); i++) {
                            var value = columns.get(i - 1).jdbcType() == Types.TIMESTAMP_WITH_TIMEZONE
                                    ? results.getObject(i, java.time.OffsetDateTime.class) : results.getObject(i);
                            row.add(jsonValue(value));
                        }
                        rows.add(row);
                    }
                    return new ResultRows(columns, rows, results.next(), null);
                }
            }
        });
    }

    private Object jsonValue(Object value) {
        return switch (value) {
            case null -> null;
            case java.math.BigDecimal decimal -> decimal.toPlainString();
            case java.math.BigInteger integer -> integer.toString();
            case Long number -> number.toString();
            case byte[] bytes -> HexFormat.of().formatHex(bytes);
            case Number number -> Double.isFinite(number.doubleValue()) ? number : number.toString();
            case Boolean flag -> flag;
            default -> value.toString();
        };
    }

    private List<Table> tables(Connection connection, Connector dialect) throws SQLException {
        var tables = new ArrayList<Table>();
        try (var rows = connection.getMetaData().getTables(connection.getCatalog(), null, "%", new String[]{"TABLE", "VIEW"})) {
            while (rows.next()) {
                String catalog = rows.getString("TABLE_CAT");
                String schema = dialect.displayedSchema(catalog, rows.getString("TABLE_SCHEM"));
                String name = rows.getString("TABLE_NAME");
                if (dialect.visibleSchema(schema)) {
                    tables.add(new Table(id(catalog, schema, name), catalog, schema, name, rows.getString("TABLE_TYPE"), List.of()));
                }
            }
        }
        return tables.stream().sorted(Comparator.comparing(Table::schema).thenComparing(Table::name)).toList();
    }

    private Table findTable(Connection connection, Connector dialect, String id) throws SQLException {
        return tables(connection, dialect).stream().filter(table -> table.id().equals(id)).findFirst().orElseThrow(() ->
                new ApiFailure(HttpStatus.NOT_FOUND, "TABLE_NOT_FOUND", "La table est absente ou inaccessible."));
    }

    private Table withKeys(Connection connection, Connector dialect, Table table) throws SQLException {
        var keys = new TreeMap<Integer, String>();
        try (var rows = connection.getMetaData().getPrimaryKeys(table.catalog(), dialect.metadataSchema(table), table.name())) {
            while (rows.next()) {
                keys.put(rows.getInt("KEY_SEQ"), rows.getString("COLUMN_NAME"));
            }
        }
        return new Table(table.id(), table.catalog(), table.schema(), table.name(), table.type(), List.copyOf(keys.values()));
    }

    private List<ForeignKey> foreignKeys(Connection connection, Connector dialect, Table table) throws SQLException {
        var keys = new ArrayList<ForeignKey>();
        try (var rows = connection.getMetaData().getImportedKeys(table.catalog(), dialect.metadataSchema(table), table.name())) {
            while (rows.next()) {
                keys.add(new ForeignKey(rows.getString("FK_NAME"), rows.getInt("KEY_SEQ"), rows.getString("FKCOLUMN_NAME"),
                        rows.getString("PKTABLE_CAT"), rows.getString("PKTABLE_SCHEM"),
                        rows.getString("PKTABLE_NAME"), rows.getString("PKCOLUMN_NAME")));
            }
        }
        return List.copyOf(keys);
    }

    private List<Column> columns(Connection connection, Connector dialect, Table table) throws SQLException {
        DatabaseMetaData metadata = connection.getMetaData();
        var columns = new ArrayList<Column>();
        String escape = metadata.getSearchStringEscape();
        try (var rows = metadata.getColumns(table.catalog(), pattern(dialect.metadataSchema(table), escape), pattern(table.name(), escape), "%")) {
            while (rows.next()) {
                if (!table.schema().equals(dialect.displayedSchema(rows.getString("TABLE_CAT"), rows.getString("TABLE_SCHEM")))
                        || !table.name().equals(rows.getString("TABLE_NAME"))) {
                    continue;
                }
                columns.add(dialect.exportColumn(new Column(rows.getString("COLUMN_NAME"), rows.getString("TYPE_NAME"),
                        rows.getInt("DATA_TYPE"), rows.getInt("NULLABLE") != DatabaseMetaData.columnNoNulls,
                        nullableInt(rows, "COLUMN_SIZE"), nullableInt(rows, "DECIMAL_DIGITS"), rows.getInt("ORDINAL_POSITION"))));
            }
        }
        return columns.stream().sorted(Comparator.comparingInt(Column::ordinal)).toList();
    }

    private String pattern(String identifier, String escape) {
        return identifier == null ? null : identifier.replace(escape, escape + escape).replace("%", escape + "%").replace("_", escape + "_");
    }

    private Integer nullableInt(ResultSet results, String name) throws SQLException {
        int value = results.getInt(name);
        return results.wasNull() ? null : value;
    }

    private String id(String catalog, String schema, String name) {
        try {
            var key = String.join("\0", Objects.toString(catalog, ""), schema, name);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException error) {
            throw new IllegalStateException(error);
        }
    }

    private <T> T withConnection(ConnectionConfig config, SqlOperation<T> operation) {
        validate(config);
        if (!reads.tryAcquire()) {
            throw new ApiFailure(HttpStatus.TOO_MANY_REQUESTS, "SOURCE_BUSY", "Lectures en cours. Réessayez dans un instant.");
        }
        try (var connection = connector(config).open(config)) {
            return operation.run(connection);
        } catch (SQLException error) {
            throw new ApiFailure(HttpStatus.SERVICE_UNAVAILABLE, "SOURCE_UNAVAILABLE",
                    "La source n’a pas répondu ou le compte ne dispose pas des droits de lecture.");
        } finally {
            reads.release();
        }
    }

    @FunctionalInterface
    private interface SqlOperation<T> { T run(Connection connection) throws SQLException; }
}
