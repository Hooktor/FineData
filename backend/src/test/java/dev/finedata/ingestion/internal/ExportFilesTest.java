package dev.finedata.ingestion.internal;

import static dev.finedata.ingestion.internal.Ingestion.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import dev.finedata.connectors.Connector.Column;
import dev.finedata.connectors.Connector.Table;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Types;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.*;
import java.util.zip.GZIPInputStream;
import org.apache.parquet.hadoop.ParquetReader;
import org.apache.parquet.hadoop.example.GroupReadSupport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class ExportFilesTest {
    private static final Table TABLE = new Table("id", "demo", "dbo", "invoice", "TABLE", List.of("id"));
    private static final List<Column> COLUMNS = List.of(new Column("id", "bigint", Types.BIGINT, false, 19, 0, 1),
            new Column("amount", "decimal", Types.DECIMAL, false, 38, 12, 2),
            new Column("label", "nvarchar", Types.NVARCHAR, true, 100, null, 3),
            new Column("date", "date", Types.DATE, true, null, null, 4),
            new Column("timestamp", "datetime2", Types.TIMESTAMP, true, null, 7, 5),
            new Column("time", "time", Types.TIME, true, null, 7, 6),
            new Column("token", "varbinary", Types.VARBINARY, true, 64, null, 7));

    @ParameterizedTest
    @EnumSource(value = Compression.class, names = {"UNCOMPRESSED", "SNAPPY", "ZSTD"})
    void parquetRoundTrip(Compression compression) throws Exception {
        var request = request(Format.PARQUET, compression, List.of());
        var storage = mock(ObjectStorage.class);
        var decimal = new BigDecimal("99999999999999999999999999.123456789012");
        when(storage.upload(any(Path.class), anyString(), eq(2L))).thenAnswer(invocation -> {
            Path local = invocation.getArgument(0);
            try (var reader = ParquetReader.builder(new GroupReadSupport(),
                    new org.apache.hadoop.fs.Path(local.toUri())).build()) {
                var row = reader.read();
                assertThat(row.getLong("id", 0)).isEqualTo(Long.MAX_VALUE);
                assertThat(new BigDecimal(new BigInteger(row.getBinary("amount", 0).getBytes()), 12)).isEqualTo(decimal);
                assertThat(row.getString("label", 0)).isEqualTo("Été, 漢字 \"A\"\r\n");
                assertThat(row.getInteger("date", 0)).isEqualTo(20454);
                assertThat(row.getLong("timestamp", 0)).isEqualTo(1767225600123456700L);
                assertThat(row.getLong("time", 0)).isEqualTo(123456700L);
                assertThat(row.getBinary("token", 0).getBytes()).containsExactly((byte) 0, (byte) 255);
                var other = reader.read();
                assertThat(other.getFieldRepetitionCount("date")).isZero();
                assertThat(other.getString("label", 0)).isEmpty();
                assertThat(reader.read()).isNull();
            }
            return new FileEntry(invocation.getArgument(1), Files.size(local), 2, "verified by storage");
        });
        try (var files = new ExportFiles(new ExportSchema(request, TABLE, COLUMNS), request, storage, "test/")) {
            files.write(new Object[]{Long.MAX_VALUE, decimal, "Été, 漢字 \"A\"\r\n", LocalDate.of(2026, 1, 1),
                    LocalDateTime.of(2026, 1, 1, 0, 0, 0, 123456700), LocalTime.ofNanoOfDay(123456700),
                    new byte[]{0, (byte) 255}}, 200);
            files.write(new Object[]{2L, decimal, "", null, null, null, null}, 100);
            files.finish();
            assertThat(files.files).hasSize(1);
        }
    }

    @ParameterizedTest
    @EnumSource(value = Compression.class, names = {"UNCOMPRESSED", "GZIP"})
    void csvRoundTripAndPartition(Compression compression) throws Exception {
        var request = request(Format.CSV, compression, List.of("date"));
        var storage = mock(ObjectStorage.class);
        when(storage.upload(any(Path.class), anyString(), eq(2L))).thenAnswer(invocation -> {
            Path local = invocation.getArgument(0);
            String key = invocation.getArgument(1);
            assertThat(key).startsWith("test/data/date=__HIVE_DEFAULT_PARTITION__/");
            try (var raw = Files.newInputStream(local);
                 var content = compression == Compression.GZIP ? new GZIPInputStream(raw) : raw) {
                assertThat(new String(content.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8))
                        .isEqualTo("\"id\",\"amount\",\"label\",\"timestamp\",\"time\",\"token\"\r\n"
                                + "\"1\",\"0.010000000000\",\"a,\"\"b\"\"\r\n\",\\N,\\N,\"AA==\"\r\n"
                                + "\"2\",\"1\",\"\",\\N,\\N,\\N\r\n");
            }
            return new FileEntry(key, Files.size(local), 2, "verified by storage");
        });
        try (var files = new ExportFiles(new ExportSchema(request, TABLE, COLUMNS), request, storage, "test/")) {
            files.write(new Object[]{1L, new BigDecimal("0.010000000000"), "a,\"b\"\r\n", null, null, null, new byte[]{0}}, 100);
            files.write(new Object[]{2L, BigDecimal.ONE, "", null, null, null, null}, 100);
            files.finish();
            assertThat(files.partitions()).isEqualTo(1);
        }
    }

    @Test
    void protectsUnicodeAndPreservesNull() {
        var protection = new Protection(Base64.getEncoder().encodeToString(new byte[32]));
        var mac = protection.session();
        var hash = Protection.apply(Policy.HASH, "alice@example.test", mac);
        assertThat(hash).isEqualTo(Protection.apply(Policy.HASH, "alice@example.test", mac));
        assertThat(hash).isNotEqualTo(Protection.apply(Policy.HASH, "bob@example.test", mac));
        assertThat(Protection.apply(Policy.PARTIAL_MASK, "👩Aliceé", mac)).isEqualTo("👩****é");
        assertThat(Protection.apply(Policy.FULL_MASK, "", mac)).isEqualTo("****");
        assertThat(Protection.apply(Policy.NULLIFY, "anything", mac)).isNull();
        assertThat(Protection.apply(Policy.HASH, null, mac)).isNull();
    }

    @Test
    void refusesUnprotectedTextPartitionAndIncompatibleCodec() {
        var request = request(Format.PARQUET, Compression.SNAPPY, List.of("label"));
        assertThatThrownBy(() -> new ExportSchema(request, TABLE, COLUMNS)).isInstanceOf(dev.finedata.web.ApiFailure.class);
        assertThatThrownBy(() -> request(Format.CSV, Compression.ZSTD, List.of()).validate())
                .isInstanceOf(dev.finedata.web.ApiFailure.class);
    }

    private static Request request(Format format, Compression codec, List<String> partitions) {
        return new Request(UUID.randomUUID(), "a".repeat(64), COLUMNS.stream()
                .map(column -> new Selection(column.name(), Policy.NONE)).toList(), "test", format, codec, partitions, 10, 10);
    }
}
