package dev.finedata.catalog.internal;

import static dev.finedata.catalog.internal.CatalogData.*;
import static dev.finedata.catalog.internal.CatalogStore.fail;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
class CatalogController {
    private final CatalogStore store;
    private final Publication publication;
    private final Queries queries;

    CatalogController(CatalogStore store, Publication publication, Queries queries) {
        this.store = store;
        this.publication = publication;
        this.queries = queries;
    }

    @GetMapping("/storage/datasets")
    Listing<Dataset> datasets(@RequestParam(defaultValue="0") @Min(0) int page,
            @RequestParam(defaultValue="25") @Min(1) @Max(100) int size,
            @RequestParam(defaultValue="") @Size(max=128) String q,
            @RequestParam(defaultValue="") @Pattern(regexp="|CSV|PARQUET") String format,
            @RequestParam(defaultValue="true") boolean published) {
        return store.list(page, size, q, format, published);
    }

    @GetMapping("/storage/datasets/{id}")
    Dataset dataset(@PathVariable UUID id) { return store.run(id).dataset(); }

    @GetMapping("/storage/datasets/{id}/schema")
    List<Field> schema(@PathVariable UUID id) { return dataset(id).fields(); }

    @GetMapping("/storage/datasets/{id}/integrity")
    List<Check> integrity(@PathVariable UUID id) { return dataset(id).checks(); }

    @GetMapping("/storage/datasets/{id}/files")
    List<ObjectInfo> files(@PathVariable UUID id,
            @RequestParam(defaultValue="") @Pattern(regexp="(?:[a-z0-9_]+=[a-zA-Z0-9_-]+/)*") @Size(max=512) String prefix,
            @RequestParam(defaultValue="0") @Min(0) int page,
            @RequestParam(defaultValue="25") @Min(1) @Max(100) int size) {
        return publication.files(id, prefix, page, size);
    }

    @GetMapping("/storage/datasets/{id}/partitions")
    List<String> partitions(@PathVariable UUID id) { return publication.partitions(id); }

    @PostMapping("/storage/datasets/{id}/publication")
    ResponseEntity<Dataset> publish(@PathVariable UUID id) {
        return ResponseEntity.accepted().location(URI.create("/api/v1/storage/datasets/"+id)).body(store.enqueue(id));
    }

    @GetMapping("/catalogs")
    List<Namespace> catalogs() { return List.of(new Namespace(CATALOG)); }

    @GetMapping("/catalogs/{catalog}/schemas")
    List<Namespace> schemas(@PathVariable String catalog) {
        allowed(catalog, SCHEMA);
        return List.of(new Namespace(SCHEMA));
    }

    @GetMapping("/catalogs/{catalog}/{schema}/tables")
    Listing<Dataset> tables(@PathVariable String catalog, @PathVariable String schema,
            @RequestParam(defaultValue="0") @Min(0) int page,
            @RequestParam(defaultValue="25") @Min(1) @Max(100) int size,
            @RequestParam(defaultValue="") @Size(max=128) String q,
            @RequestParam(defaultValue="") @Pattern(regexp="|CSV|PARQUET") String format) {
        allowed(catalog, schema);
        return store.list(page, size, q, format, true);
    }

    @GetMapping("/catalogs/{catalog}/{schema}/{table}")
    Dataset table(@PathVariable String catalog, @PathVariable String schema, @PathVariable String table) {
        allowed(catalog, schema);
        if (table.matches("ds_[a-f0-9]{32}")) {
            var id = table.substring(3).replaceFirst("(.{8})(.{4})(.{4})(.{4})(.{12})", "$1-$2-$3-$4-$5");
            var dataset = dataset(UUID.fromString(id));
            if (dataset.state().equals("PUBLISHED")) return dataset;
        }
        throw fail(HttpStatus.NOT_FOUND, "TABLE_NOT_FOUND", "Table non publiée ou introuvable.");
    }

    private void allowed(String catalog, String schema) {
        if (!CATALOG.equals(catalog) || !SCHEMA.equals(schema)) {
            throw fail(HttpStatus.NOT_FOUND, "NAMESPACE_DENIED", "Catalogue ou schéma indisponible.");
        }
    }

    @PostMapping("/queries")
    ResponseEntity<Queries.Query> query(@Valid @RequestBody Queries.Request request) {
        var query = queries.submit(request);
        return ResponseEntity.accepted().location(URI.create("/api/v1/queries/"+query.id())).body(query);
    }

    @GetMapping("/queries/{id}")
    Queries.Query query(@PathVariable UUID id) { return queries.query(id); }

    @GetMapping("/queries/{id}/results")
    Queries.Results results(@PathVariable UUID id) { return queries.results(id); }

    @GetMapping("/queries")
    Queries.History history(@RequestParam(defaultValue="0") @Min(0) int page,
            @RequestParam(defaultValue="25") @Min(1) @Max(100) int size) { return queries.history(page,size); }
}
