package dev.finedata.benchmarks.internal;

import static dev.finedata.benchmarks.internal.Benchmark.*;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
class BenchmarkController {
    private final BenchmarkService benchmarks;

    BenchmarkController(BenchmarkService benchmarks) { this.benchmarks = benchmarks; }

    @PostMapping("/benchmarks")
    ResponseEntity<Campaign> create(@Valid @RequestBody Request request) {
        var campaign = benchmarks.create(request);
        return ResponseEntity.created(location(campaign.id())).body(campaign);
    }

    @PostMapping("/benchmarks/{id}/launch")
    ResponseEntity<Campaign> launch(@PathVariable UUID id) {
        return ResponseEntity.accepted().location(location(id)).body(benchmarks.launch(id));
    }

    @GetMapping("/benchmarks")
    Page history(@RequestParam(defaultValue="0") @Min(0) int page,
                 @RequestParam(defaultValue="25") @Min(1) @Max(100) int size) {
        return benchmarks.history(page, size);
    }

    @GetMapping("/benchmarks/{id}")
    Campaign campaign(@PathVariable UUID id) { return benchmarks.get(id); }

    @GetMapping("/benchmarks/{id}/configurations")
    List<Scenario> configurations(@PathVariable UUID id) { return benchmarks.scenarios(id); }

    @GetMapping("/benchmarks/{id}/results")
    List<Run> results(@PathVariable UUID id) { return benchmarks.runs(id); }

    @GetMapping("/benchmarks/{id}/compare")
    BenchmarkComparison.Comparison compare(@PathVariable UUID id) { return benchmarks.compare(id); }

    @GetMapping("/benchmarks/{id}/export")
    ResponseEntity<?> export(@PathVariable UUID id, @RequestParam(defaultValue="json") String format) {
        var response = ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=benchmark-" + id + "." + format);
        return switch (format) {
            case "csv" -> response.contentType(new MediaType("text", "csv", StandardCharsets.UTF_8)).body(benchmarks.csv(id));
            case "json" -> response.contentType(MediaType.APPLICATION_JSON).body(benchmarks.export(id));
            default -> throw BenchmarkService.invalidExport();
        };
    }

    @GetMapping("/dashboard/summary")
    Dashboard dashboard() { return benchmarks.dashboard(); }

    private static URI location(UUID id) { return URI.create("/api/v1/benchmarks/" + id); }
}
