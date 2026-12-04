package com.jyothi.orchestrator.audit;

import static org.assertj.core.api.Assertions.assertThat;

import com.jyothi.orchestrator.common.Json;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AuditChainTest {

    static final UUID RUN = UUID.fromString("00000000-0000-0000-0000-000000000001");

    static List<AuditEvent> chain(int n) {
        List<AuditEvent> events = new ArrayList<>();
        String prev = AuditChain.GENESIS;
        for (int seq = 1; seq <= n; seq++) {
            Instant at = Instant.parse("2026-01-01T00:00:00Z").plusSeconds(seq);
            var payload = Json.object().put("n", seq);
            String hash = AuditChain.hash(prev, RUN, seq, at, "system", "T", "s", 1, null, payload);
            events.add(new AuditEvent(RUN, seq, at, "system", "T", "s", 1, null, payload, prev, hash));
            prev = hash;
        }
        return events;
    }

    @Test
    void anIntactChainVerifies() {
        List<AuditEvent> events = chain(5);
        AuditChain.Verification v = AuditChain.verify(events, events.get(4).hash(), 5);
        assertThat(v.valid()).isTrue();
        assertThat(v.headHash()).isEqualTo(events.get(4).hash());
        assertThat(AuditChain.verify(List.of(), AuditChain.GENESIS, 0).valid()).isTrue();
    }

    @Test
    void hashDependsOnPredecessorAndPayloadButNotKeyOrder() {
        Instant at = Instant.parse("2026-01-01T00:00:00Z");
        String h1 = AuditChain.hash(AuditChain.GENESIS, RUN, 1, at, "a", "T", null, null, null, Json.parse("{\"x\":1,\"y\":2}"));
        String h2 = AuditChain.hash(AuditChain.GENESIS, RUN, 1, at, "a", "T", null, null, null, Json.parse("{\"y\":2,\"x\":1}"));
        String h3 = AuditChain.hash("f".repeat(64), RUN, 1, at, "a", "T", null, null, null, Json.parse("{\"x\":1,\"y\":2}"));
        assertThat(h1).isEqualTo(h2).isNotEqualTo(h3).hasSize(64);
    }

    @Test
    void tamperedContentIsReportedAtItsSeq() {
        List<AuditEvent> events = new ArrayList<>(chain(5));
        AuditEvent e = events.get(2);
        events.set(2, new AuditEvent(e.runId(), e.seq(), e.occurredAt(), "mallory", e.type(), e.stageId(), e.generation(),
                e.attempt(), e.payload(), e.prevHash(), e.hash()));
        AuditChain.Verification v = AuditChain.verify(events, chain(5).get(4).hash(), 5);
        assertThat(v.valid()).isFalse();
        assertThat(v.firstInvalidSeq()).isEqualTo(3);
    }

    @Test
    void aMissingMiddleEventAndATruncatedEndAreReported() {
        List<AuditEvent> events = new ArrayList<>(chain(5));
        String head = events.get(4).hash();
        List<AuditEvent> gap = new ArrayList<>(events);
        gap.remove(1);
        assertThat(AuditChain.verify(gap, head, 5).firstInvalidSeq()).isEqualTo(2);
        List<AuditEvent> truncated = events.subList(0, 4);
        AuditChain.Verification v = AuditChain.verify(truncated, head, 5);
        assertThat(v.valid()).isFalse();
        assertThat(v.firstInvalidSeq()).isEqualTo(5);
    }
}
