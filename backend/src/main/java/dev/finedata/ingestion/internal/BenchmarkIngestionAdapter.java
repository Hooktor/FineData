package dev.finedata.ingestion.internal;

import dev.finedata.ingestion.BenchmarkIngestion;
import jakarta.validation.Validator;
import java.util.UUID;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Service
class BenchmarkIngestionAdapter implements BenchmarkIngestion {
    private final JobStore jobs;
    private final JsonMapper json;
    private final Validator validator;

    BenchmarkIngestionAdapter(JobStore jobs, JsonMapper json, Validator validator) {
        this.jobs = jobs;
        this.json = json;
        this.validator = validator;
    }

    public UUID enqueue(JsonNode body, String key) {
        var request = json.convertValue(body, Ingestion.Request.class);
        if (!validator.validate(request).isEmpty()) throw Ingestion.invalid("Configuration d’ingestion du benchmark invalide.");
        request.validate();
        return jobs.submit(request, key).id();
    }

    public JsonNode job(UUID id) { return json.valueToTree(jobs.job(id)); }

    public JsonNode result(UUID id) { return json.valueToTree(jobs.result(id)); }
}
