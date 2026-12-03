package dev.finedata.catalog.internal;

import static dev.finedata.catalog.internal.IcebergData.*;
import static dev.finedata.catalog.internal.IcebergSql.*;
import static org.assertj.core.api.Assertions.*;

import dev.finedata.web.ApiFailure;
import java.util.List;
import org.junit.jupiter.api.Test;

class IcebergSqlTest {
    @Test
    void partitionUsesPublishedNameAndRejectsProtectedValues() {
        var fields = List.of(
                new CatalogData.Field("Invoice Date", "invoice_date", "DATE", null, null, false, "NONE", false),
                new CatalogData.Field("email", "email", "TEXT", null, null, true, "HASH", false));
        assertThat(partition(new Partition(Transform.MONTH, "Invoice Date"), fields))
                .isEqualTo(", partitioning=ARRAY['month(\"invoice_date\")']");
        assertThat(partition(new Partition(Transform.IDENTITY, "Invoice Date"), fields))
                .isEqualTo(", partitioning=ARRAY['\"invoice_date\"']");
        assertThat(partition(null, fields)).isEmpty();
        assertThatThrownBy(() -> partition(new Partition(Transform.IDENTITY, "email"), fields))
                .isInstanceOf(ApiFailure.class);
        assertThatThrownBy(() -> partition(new Partition(Transform.MONTH, "absent"), fields))
                .isInstanceOf(ApiFailure.class);
    }

    @Test
    void snapshotIdentifierPreservesFullBigintAndRefusesSqlText() {
        assertThat(parseSnapshot("8765432109876543210")).isEqualTo(8765432109876543210L);
        assertThatThrownBy(() -> parseSnapshot("9999999999999999999")).isInstanceOf(ApiFailure.class);
        assertThatThrownBy(() -> parseSnapshot("1 OR 1=1")).isInstanceOf(ApiFailure.class);
    }
}
