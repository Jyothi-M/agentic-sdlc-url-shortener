package com.jyothi.orchestrator.artifact;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.UUID;

/**
 * A read-only artifact version.
 *
 * @param producedByAttempt the stage attempt that produced it, or null for human/system artifacts
 * @param supersedes        id of the previous version of the same key, or null for version 1
 */
public record ArtifactRef(
        long id,
        UUID runId,
        String key,
        int version,
        String sha256,
        JsonNode content,
        String producedByStage,
        Integer generation,
        Long producedByAttempt,
        String actor,
        Long supersedes,
        Instant createdAt) {

    /** {@code key vN}, as shown to humans. */
    public String label() {
        return key + " v" + version;
    }
}
