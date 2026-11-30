package dev.finedata.catalog.internal;

import dev.finedata.catalog.BenchmarkCatalog;
import dev.finedata.web.ApiFailure;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

@Service
class BenchmarkCatalogAdapter implements BenchmarkCatalog {
    private final CatalogStore catalog;
    private final Queries queries;
    private final JsonMapper json;

    BenchmarkCatalogAdapter(CatalogStore catalog, Queries queries, JsonMapper json) {
        this.catalog = catalog;
        this.queries = queries;
        this.json = json;
    }

    public void enqueue(UUID job) { catalog.enqueue(job); }

    public Optional<Publication> publication(UUID job) {
        try {
            return Optional.of(new Publication(json.valueToTree(catalog.run(job).dataset()), catalog.benchmarkMetrics(job)));
        } catch (ApiFailure error) {
            if (error.status().value() == 404) return Optional.empty();
            throw error;
        }
    }

    public Query query(String sql) throws InterruptedException {
        var entry = queries.submit(new Queries.Request(sql, 500, 30));
        long deadline = System.nanoTime() + java.time.Duration.ofSeconds(45).toNanos();
        while (entry.state().equals("RUNNING") && System.nanoTime() < deadline) {
            Thread.sleep(150);
            entry = queries.query(entry.id());
        }
        return new Query(json.valueToTree(entry), entry.state().equals("COMPLETED")
                ? json.valueToTree(queries.results(entry.id())) : json.nullNode());
    }
}
