package dev.finedata.ingestion.internal;

import static dev.finedata.ingestion.internal.Ingestion.*;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/storage")
class JobsController {
    private final JobStore jobs;
    private final Pipeline pipeline;

    JobsController(JobStore jobs, Pipeline pipeline) {
        this.jobs = jobs;
        this.pipeline = pipeline;
    }

    @PostMapping("/jobs")
    ResponseEntity<Job> submit(@Valid @RequestBody Request request,
                               @RequestHeader(value = "Idempotency-Key", required = false)
                               @Pattern(regexp = "[A-Za-z0-9._:-]{1,128}") String key) {
        request.validate();
        var job = jobs.submit(request, key);
        return ResponseEntity.accepted().location(URI.create("/api/v1/storage/jobs/" + job.id())).body(job);
    }

    @GetMapping("/jobs")
    Page list(@RequestParam(defaultValue = "0") @Min(0) int page,
              @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size,
              @RequestParam(required = false) Status status,
              @RequestParam(value = "source_id", required = false) UUID source,
              @RequestParam(required = false) Format format,
              @RequestParam(defaultValue = "") @Size(max = 128) String q) {
        return jobs.jobs(page, size, status, source, format, q);
    }

    @GetMapping("/jobs/{id}")
    Job job(@PathVariable UUID id) { return jobs.job(id); }

    @GetMapping("/jobs/{id}/result")
    Result result(@PathVariable UUID id) { return jobs.result(id); }

    @PostMapping("/preview")
    Preview preview(@Valid @RequestBody Request request) { return pipeline.preview(request); }
}
