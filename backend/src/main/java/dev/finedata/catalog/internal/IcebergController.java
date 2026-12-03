package dev.finedata.catalog.internal;

import static dev.finedata.catalog.internal.IcebergData.*;
import static dev.finedata.catalog.internal.IcebergSql.invalid;

import dev.finedata.ingestion.BenchmarkIngestion;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import java.net.URI;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/iceberg")
@ConditionalOnProperty(name="finedata.iceberg-enabled", havingValue="true")
class IcebergController {
    private static final String KEY = "[A-Za-z0-9._:-]{1,128}";
    private final IcebergStore store;
    private final IcebergReader reader;
    private final BenchmarkIngestion ingestion;

    IcebergController(IcebergStore store, IcebergReader reader, BenchmarkIngestion ingestion) {
        this.store = store;
        this.reader = reader;
        this.ingestion = ingestion;
    }

    @GetMapping("/tables")
    List<Table> list() { return store.list(); }

    @PostMapping("/tables")
    ResponseEntity<Operation> create(@Valid @RequestBody Create input,
            @RequestHeader("Idempotency-Key") @Pattern(regexp=KEY) String key) {
        if ((input.jobId() == null) == (input.ingestion() == null)) {
            throw invalid("Indiquez une ingestion existante ou une configuration d’extraction.");
        }
        if (input.jobId() == null && !"PARQUET".equals(input.ingestion().path("format").asText())) {
            throw invalid("Le staging d’une table Iceberg doit être en Parquet.");
        }
        if (input.jobId() != null) ingestion.job(input.jobId());
        return accepted(store.create(input, key));
    }

    @GetMapping("/tables/{id}")
    Metadata describe(@PathVariable UUID id) { return reader.describe(id); }

    @PostMapping("/tables/{id}/append")
    ResponseEntity<Operation> append(@PathVariable UUID id, @Valid @RequestBody Append input,
            @RequestHeader("Idempotency-Key") @Pattern(regexp=KEY) String key) {
        ingestion.job(input.jobId());
        return accepted(store.submit(id, Kind.APPEND, input, input.jobId(), key));
    }

    @PostMapping("/tables/{id}/columns")
    ResponseEntity<Operation> evolve(@PathVariable UUID id, @Valid @RequestBody AddColumn input,
            @RequestHeader("Idempotency-Key") @Pattern(regexp=KEY) String key) {
        return accepted(store.submit(id, Kind.ADD_COLUMN, input, null, key));
    }

    @GetMapping("/tables/{id}/snapshots")
    List<Snapshot> snapshots(@PathVariable UUID id) { return reader.history(id); }

    @GetMapping("/tables/{id}/partitions")
    List<PartitionInfo> partitions(@PathVariable UUID id) { return reader.partitions(id); }

    @GetMapping("/tables/{id}/files")
    List<FileInfo> files(@PathVariable UUID id) { return reader.files(id); }

    @GetMapping("/tables/{id}/preview")
    Preview preview(@PathVariable UUID id, @RequestParam(required=false) String snapshot,
            @RequestParam(required=false) OffsetDateTime at) { return reader.preview(id, snapshot, at); }

    @GetMapping("/tables/{id}/compare")
    Comparison compare(@PathVariable UUID id, @RequestParam String from, @RequestParam String to) {
        return reader.compare(id, from, to);
    }

    @GetMapping("/operations/{id}")
    Operation operation(@PathVariable UUID id) { return store.task(id).operation(); }

    private static ResponseEntity<Operation> accepted(Operation operation) {
        return ResponseEntity.accepted().location(URI.create("/api/v1/iceberg/operations/" + operation.id())).body(operation);
    }
}
