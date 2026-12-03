package dev.finedata.sources.internal;

import dev.finedata.connectors.Connector.*;
import dev.finedata.connectors.ConnectorManager.Capability;
import dev.finedata.sources.internal.SourceContracts.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
class SourcesController {
    private final SourceService sources;

    SourcesController(SourceService sources) { this.sources = sources; }

    @GetMapping("/connectors")
    List<Capability> connectors() { return sources.capabilities(); }

    @GetMapping("/sources")
    Listing<Source> list(@RequestParam(defaultValue = "") @Size(max = 200) String search,
                         @RequestParam(required = false) Status status,
                         @RequestParam(defaultValue = "") @Pattern(regexp = "|sqlserver|postgresql|mysql") String engine,
                         @RequestParam(defaultValue = "0") @Min(0) int page,
                         @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
        return sources.list(search, status, engine, page, size);
    }

    @GetMapping("/sources/{id}")
    Source get(@PathVariable UUID id) { return sources.get(id); }

    @PostMapping("/sources")
    ResponseEntity<Source> create(@Valid @RequestBody Save request) {
        var result = sources.create(request);
        return ResponseEntity.created(URI.create("/api/v1/sources/" + result.id())).body(result);
    }

    @PutMapping("/sources/{id}")
    Source replace(@PathVariable UUID id, @Valid @RequestBody Save request) { return sources.replace(id, request); }

    @DeleteMapping("/sources/{id}")
    ResponseEntity<Void> delete(@PathVariable UUID id) {
        sources.delete(id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/connection-tests")
    ResponseEntity<Diagnostics.Result> test(@Valid @RequestBody Input input) { return accepted(sources.test(input)); }

    @PostMapping("/sources/{id}/test")
    ResponseEntity<Diagnostics.Result> retest(@PathVariable UUID id) { return accepted(sources.retest(id)); }

    @GetMapping("/connection-tests/{id}")
    Diagnostics.Result testStatus(@PathVariable UUID id) { return sources.readTest(id); }

    @DeleteMapping("/connection-tests/{id}")
    ResponseEntity<Diagnostics.Result> cancel(@PathVariable UUID id) {
        return ResponseEntity.accepted().body(sources.cancelTest(id));
    }

    @GetMapping("/sources/{id}/schemas")
    List<String> schemas(@PathVariable UUID id) { return sources.schemas(id); }

    @GetMapping("/sources/{id}/tables")
    Listing<Table> tables(@PathVariable UUID id, @RequestParam(required = false) @Size(max = 200) String schema,
                          @RequestParam(defaultValue = "") @Size(max = 200) String search,
                          @RequestParam(defaultValue = "0") @Min(0) int page,
                          @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
        return sources.tables(id, schema, search, page, size);
    }

    @GetMapping("/sources/{id}/tables/{tableId}")
    Table table(@PathVariable UUID id, @PathVariable @Size(max = 200) String tableId) {
        return sources.table(id, tableId);
    }

    @GetMapping("/sources/{id}/tables/{tableId}/columns")
    List<Column> columns(@PathVariable UUID id, @PathVariable @Size(max = 200) String tableId) {
        return sources.columns(id, tableId);
    }

    @GetMapping("/sources/{id}/tables/{tableId}/preview")
    ResultRows preview(@PathVariable UUID id, @PathVariable @Size(max = 200) String tableId,
                       @RequestParam(defaultValue = "25") @Min(1) @Max(100) int limit) {
        return sources.preview(id, tableId, limit);
    }

    private ResponseEntity<Diagnostics.Result> accepted(Diagnostics.Result test) {
        return ResponseEntity.accepted().location(URI.create("/api/v1/connection-tests/" + test.id())).body(test);
    }
}
