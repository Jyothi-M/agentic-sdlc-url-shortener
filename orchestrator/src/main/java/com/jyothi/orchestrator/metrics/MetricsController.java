package com.jyothi.orchestrator.metrics;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Tag(name = "Metrics", description = "Summary computed from persisted runs")
class MetricsController {

    private final MetricsSummaryService summary;

    MetricsController(MetricsSummaryService summary) {
        this.summary = summary;
    }

    @GetMapping("/api/v1/metrics/summary")
    @Operation(summary = "Success rate, retries/fallbacks/re-plans/rollbacks per run, MTTR, latencies; runs created within ?since= (default 30d)")
    Map<String, Object> summary(@RequestParam(required = false) String since) {
        return summary.summary(since);
    }
}
