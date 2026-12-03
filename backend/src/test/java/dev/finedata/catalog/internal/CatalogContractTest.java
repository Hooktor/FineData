package dev.finedata.catalog.internal;

import static org.assertj.core.api.Assertions.*;

import dev.finedata.web.ApiFailure;
import java.io.PushbackReader;
import java.io.StringReader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class CatalogContractTest {
    private static final String ICEBERG = "iceberg.finedata_iceberg.it_00000000000000000000000000000006";
    private static final String VERSIONED = ICEBERG + " FOR VERSION AS OF 5516828541592109281";
    private static final String TIMESTAMPED = ICEBERG + " FOR TIMESTAMP AS OF TIMESTAMP '2026-11-30 19:55:00 UTC'";

    @Test
    void readsQuotedCsvExactly() throws Exception {
        var data = "\"é,\"\"c\"\"\\nligne\",\\N,\"\",\"\\N\"\r\n".replace("\\n", "\n");
        var reader = new PushbackReader(new StringReader(data));
        assertThat(CsvParquet.row(reader)).containsExactly("é,\"c\"\nligne", null, "", "\\N");
        assertThat(CsvParquet.row(reader)).isNull();
    }

    @Test
    void failsOnMalformedCsv() {
        var reader = new PushbackReader(new StringReader("\"broken\r\n"));
        assertThatThrownBy(() -> CsvParquet.row(reader)).isInstanceOf(java.io.EOFException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "DELETE FROM lake.finedata.t",
        "/* comment */ DROP TABLE lake.finedata.t",
        "SELECT 1; CREATE TABLE other (n bigint)",
        "CREATE TABLE t AS SELECT 1",
        "CALL lake.system.sync_partition_metadata('finedata','t','ADD')",
        "SET SESSION query_max_run_time = '1h'"
    })
    void rejectsNonReadStatements(String sql) {
        assertThatThrownBy(() -> Queries.validateSql(sql)).isInstanceOf(ApiFailure.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"SELECT ';' AS symbol", "-- read\nWITH x AS (SELECT 1 AS id) SELECT * FROM x", "SELECT 1 UNION ALL SELECT 2"})
    void acceptsSingleReadStatements(String sql) {
        assertThatCode(() -> Queries.validateSql(sql)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "SELECT * FROM " + VERSIONED,
        "WITH previous AS (SELECT * FROM " + TIMESTAMPED + ") SELECT * FROM previous",
        "SELECT * FROM \"iceberg\".\"finedata_iceberg\".\"it_00000000000000000000000000000006\"\nfor version as of 1 AS older",
        "SELECT * FROM " + VERSIONED + " AS a JOIN " + TIMESTAMPED + " AS b ON a.id = b.id"
    })
    void acceptsIcebergTimeTravelInReadStatements(String sql) {
        assertThatCode(() -> Queries.validateSql(sql)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "CREATE TABLE " + ICEBERG + " AS SELECT * FROM " + TIMESTAMPED,
        "INSERT INTO " + ICEBERG + " SELECT * FROM " + VERSIONED,
        "UPDATE " + ICEBERG + " SET id = (SELECT max(id) FROM " + VERSIONED + ")",
        "DELETE FROM " + ICEBERG + " WHERE id IN (SELECT id FROM " + VERSIONED + ")",
        "SELECT * FROM " + TIMESTAMPED + "; DROP TABLE " + ICEBERG,
        "SELECT * FROM lake.finedata.it_00000000000000000000000000000006 FOR VERSION AS OF 1",
        "SELECT * FROM iceberg.other.it_00000000000000000000000000000006 FOR VERSION AS OF 1",
        "SELECT * FROM " + ICEBERG + " FOR VERSION AS OF (SELECT 1)",
        "SELECT * FROM " + ICEBERG + " FOR VERSION AS OF 1.5"
    })
    void rejectsWritesAndUnsupportedTimeTravel(String sql) {
        assertThatThrownBy(() -> Queries.validateSql(sql)).isInstanceOf(ApiFailure.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "SELECT 'a'' " + VERSIONED + "'",
        "SELECT \"a\"\" " + VERSIONED + "\"",
        "SELECT 1 /* " + TIMESTAMPED + " */",
        "-- " + VERSIONED + "\nSELECT 1"
    })
    void preservesTimeTravelTextInQuotedTokensAndComments(String sql) {
        assertThat(IcebergTimeTravelSql.forValidation(sql)).isEqualTo(sql);
    }
}
