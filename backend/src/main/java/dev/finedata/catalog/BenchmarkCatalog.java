package dev.finedata.catalog;

import java.util.Optional;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

public interface BenchmarkCatalog {
    record Publication(JsonNode dataset, JsonNode metrics) {}
    record Query(JsonNode execution, JsonNode results) {}

    void enqueue(UUID job);
    Optional<Publication> publication(UUID job);
    Query query(String sql) throws InterruptedException;
}
