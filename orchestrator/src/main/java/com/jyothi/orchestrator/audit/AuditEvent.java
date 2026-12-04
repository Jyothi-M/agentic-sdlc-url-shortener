package com.jyothi.orchestrator.audit;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.UUID;

/** One audit event as stored. {@code hash = SHA-256(prevHash ‖ canonical-json(fields except hashes))}. */
public record AuditEvent(
        UUID runId,
        int seq,
        Instant occurredAt,
        String actor,
        String type,
        String stageId,
        Integer generation,
        Integer attempt,
        JsonNode payload,
        String prevHash,
        String hash) {}
