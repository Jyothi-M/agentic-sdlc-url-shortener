package com.jyothi.orchestrator.audit;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/runs/{runId}/audit")
@Tag(name = "Audit", description = "Append-only, hash-chained audit trail per run")
class AuditController {

    private final AuditLog auditLog;

    AuditController(AuditLog auditLog) {
        this.auditLog = auditLog;
    }

    @GetMapping
    @Operation(summary = "Audit events of a run, in order")
    List<AuditEvent> events(@PathVariable UUID runId) {
        return auditLog.events(runId);
    }

    @GetMapping("/verify")
    @Operation(summary = "Recompute the hash chain and compare it with the run's anchored head hash and count")
    AuditChain.Verification verify(@PathVariable UUID runId) {
        return auditLog.verify(runId);
    }
}
