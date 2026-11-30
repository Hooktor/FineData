package dev.finedata.ingestion;

import java.util.UUID;
import tools.jackson.databind.JsonNode;

public interface BenchmarkIngestion {
    UUID enqueue(JsonNode request, String key);
    JsonNode job(UUID id);
    JsonNode result(UUID id);
}
