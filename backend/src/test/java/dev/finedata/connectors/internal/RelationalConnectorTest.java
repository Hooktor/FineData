package dev.finedata.connectors.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import dev.finedata.connectors.Connector.Column;
import java.sql.Connection;
import java.sql.Types;
import java.util.List;
import org.junit.jupiter.api.Test;

class RelationalConnectorTest {
    @Test
    void postgresUsesQuotedIdentifiersAndAReadOnlyCursorTransaction() throws Exception {
        var dialect = new PostgresConnector();
        assertThat(dialect.previewSql(dialect.quote("a\"b") + ".\"Mixed\"", List.of("\"%_col\""), List.of("a\"b"), 3))
                .isEqualTo("SELECT \"%_col\" FROM \"a\"\"b\".\"Mixed\" ORDER BY \"a\"\"b\" LIMIT 3");
        assertThat(dialect.exportColumn(column("uuid", Types.OTHER, 36)).jdbcType()).isEqualTo(Types.VARCHAR);
        assertThat(dialect.exportColumn(column("timestamptz", Types.TIMESTAMP, 6)).jdbcType()).isEqualTo(Types.TIMESTAMP_WITH_TIMEZONE);
        assertThat(dialect.exportColumn(column("jsonb", Types.OTHER, null)).jdbcType()).isEqualTo(Types.OTHER);
        var connection = mock(Connection.class);
        dialect.prepareScan(connection);
        var order = inOrder(connection);
        order.verify(connection).setReadOnly(true);
        order.verify(connection).setAutoCommit(false);
    }

    @Test
    void mysqlPreservesUnsignedAndBitWidthsAndRejectsJdbcSeparators() {
        var dialect = new MysqlConnector();
        assertThat(dialect.exportColumn(column("BIGINT UNSIGNED", Types.BIGINT, 20)))
                .isEqualTo(new Column("value", "BIGINT UNSIGNED", Types.DECIMAL, true, 20, 0, 1));
        assertThat(dialect.exportColumn(column("INT UNSIGNED", Types.INTEGER, 10)).jdbcType()).isEqualTo(Types.BIGINT);
        assertThat(dialect.exportColumn(column("BIT", Types.BIT, 1)).jdbcType()).isEqualTo(Types.BOOLEAN);
        var bits = dialect.exportColumn(column("BIT", Types.BIT, 9));
        assertThat(bits.jdbcType()).isEqualTo(Types.VARBINARY);
        assertThat(dialect.scanColumn(bits)).isEqualTo("CAST(`value` AS BINARY)");
        assertThat(dialect.quote("a`b")).isEqualTo("`a``b`");
        assertThat(dialect.validDatabase("finedata_demo")).isTrue();
        assertThat(dialect.validDatabase("db?allowMultiQueries=true")).isFalse();
    }

    private static Column column(String type, int jdbcType, Integer size) {
        return new Column("value", type, jdbcType, true, size, null, 1);
    }
}
