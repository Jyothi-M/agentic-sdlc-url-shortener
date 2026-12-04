package com.jyothi.orchestrator.audit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.jyothi.orchestrator.common.Json;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * The hash chain (docs/ARCHITECTURE.md §14), as pure functions:
 * {@code hash(n) = SHA-256(hash(n-1) ‖ canonical-json{runId, seq, occurredAt, actor, type, stageId, generation, attempt, payload})},
 * {@code hash(0) = 64 × "0"}.
 */
public final class AuditChain {

    public static final String GENESIS = "0".repeat(64);

    private AuditChain() {}

    public static String hash(String prevHash, UUID runId, int seq, Instant occurredAt, String actor, String type,
                              String stageId, Integer generation, Integer attempt, JsonNode payload) {
        ObjectNode body = Json.object();
        body.put("runId", runId.toString());
        body.put("seq", seq);
        body.put("occurredAt", occurredAt.toString());
        body.put("actor", actor);
        body.put("type", type);
        body.put("stageId", stageId);
        if (generation == null) {
            body.putNull("generation");
        } else {
            body.put("generation", generation);
        }
        if (attempt == null) {
            body.putNull("attempt");
        } else {
            body.put("attempt", attempt);
        }
        body.set("payload", payload);
        return Json.sha256(prevHash + Json.canonical(body));
    }

    public static String hash(AuditEvent e) {
        return hash(e.prevHash(), e.runId(), e.seq(), e.occurredAt(), e.actor(), e.type(), e.stageId(),
                e.generation(), e.attempt(), e.payload());
    }

    /**
     * Recomputes the chain and compares its end with the anchor stored on the run (head hash and count),
     * which catches events deleted from the end.
     */
    public static Verification verify(List<AuditEvent> events, String anchoredHead, int anchoredCount) {
        String prev = GENESIS;
        for (int i = 0; i < events.size(); i++) {
            AuditEvent e = events.get(i);
            int expectedSeq = i + 1;
            if (e.seq() != expectedSeq) {
                return Verification.invalid(events.size(), prev, expectedSeq, "event " + expectedSeq + " is missing");
            }
            if (!e.prevHash().equals(prev)) {
                return Verification.invalid(events.size(), prev, e.seq(), "prev_hash does not link to event " + (e.seq() - 1));
            }
            String recomputed = hash(e);
            if (!recomputed.equals(e.hash())) {
                return Verification.invalid(events.size(), prev, e.seq(), "content does not match its hash");
            }
            prev = recomputed;
        }
        if (events.size() != anchoredCount || !prev.equals(anchoredHead)) {
            int firstInvalid = Math.min(events.size(), anchoredCount) + 1;
            return Verification.invalid(events.size(), prev, firstInvalid,
                    "chain ends at event " + events.size() + " but the run anchor records " + anchoredCount
                            + " events (truncated or appended outside the application)");
        }
        return new Verification(true, events.size(), prev, null, null);
    }

    /** Result of {@code GET …/audit/verify}. */
    public record Verification(boolean valid, int events, String headHash, Integer firstInvalidSeq, String reason) {
        static Verification invalid(int events, String head, int seq, String reason) {
            return new Verification(false, events, head, seq, reason);
        }
    }
}
