package com.jyothi.orchestrator.report;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Tag(name = "Report", description = "Markdown run report")
class ReportController {

    private final RunReportService reports;

    ReportController(RunReportService reports) {
        this.reports = reports;
    }

    @GetMapping(value = "/api/v1/runs/{runId}/report", produces = "text/markdown")
    @Operation(summary = "The run report as Markdown (also written to app.reports.dir/<runId>.md)")
    String report(@PathVariable UUID runId) {
        return reports.render(runId);
    }
}
