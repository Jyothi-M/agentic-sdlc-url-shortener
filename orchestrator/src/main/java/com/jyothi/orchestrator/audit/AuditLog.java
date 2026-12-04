package com.jyothi.orchestrator.audit;

import com.fasterxml.jackson.databind.JsonNode;
import com.jyothi.orchestrator.common.ApiErrors.NotFoundException;
import com.jyothi.orchestrator.common.AppClock;
import com.jyothi.orchestrator.common.Json;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The append-only audit log. There is deliberately no update or delete method, and a database trigger
 * rejects both. Appends must run inside the caller's transaction while it holds the run-row lock (the engine
 * always does), which serializes {@code seq} per run; the run's head hash and count are updated in the same
 * transaction.
 */
@Service
public class AuditLog {

    private final JdbcClient jdbc;
    private final AppClock clock;

    AuditLog(JdbcClient jdbc, AppClock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public AuditEvent append(UUID runId, String actor, String type, String stageId, Integer generation,
                             Integer attempt, JsonNode payload) {
        Anchor head = anchor(runId);
        int seq = head.count() + 1;
        Instant now = clock.instant();
        JsonNode body = payload == null ? Json.object() : payload;
        String hash = AuditChain.hash(head.hash(), runId, seq, now, actor, type, stageId, generation, attempt, body);
        jdbc.sql("""
                insert into audit_event (run_id, seq, occurred_at, actor, type, stage_id, generation, attempt, payload, prev_hash, hash)
                values (?, ?, ?, ?, ?, ?, ?, ?, cast(? as jsonb), ?, ?)""")
                .params(runId, seq, Timestamp.from(now), actor, type, stageId, generation, attempt,
                        Json.canonical(body), head.hash(), hash)
                .update();
        jdbc.sql("update workflow_run set audit_head_hash = ?, audit_event_count = ? where id = ?")
                .params(hash, seq, runId).update();
        return new AuditEvent(runId, seq, now, actor, type, stageId, generation, attempt, body, head.hash(), hash);
    }

    public List<AuditEvent> events(UUID runId) {
        anchor(runId);
        return jdbc.sql("""
                select run_id, seq, occurred_at, actor, type, stage_id, generation, attempt, payload::text as payload, prev_hash, hash
                from audit_event where run_id = ? order by seq""")
                .param(runId)
                .query((rs, i) -> new AuditEvent(
                        rs.getObject("run_id", UUID.class),
                        rs.getInt("seq"),
                        rs.getTimestamp("occurred_at").toInstant(),
                        rs.getString("actor"),
                        rs.getString("type"),
                        rs.getString("stage_id"),
                        (Integer) rs.getObject("generation"),
                        (Integer) rs.getObject("attempt"),
                        Json.parse(rs.getString("payload")),
                        rs.getString("prev_hash"),
                        rs.getString("hash")))
                .list();
    }

    public AuditChain.Verification verify(UUID runId) {
        Anchor head = anchor(runId);
        return AuditChain.verify(events(runId), head.hash(), head.count());
    }

    public Anchor anchor(UUID runId) {
        return jdbc.sql("select audit_head_hash, audit_event_count from workflow_run where id = ?")
                .param(runId)
                .query((rs, i) -> new Anchor(rs.getString(1), rs.getInt(2)))
                .optional()
                .orElseThrow(() -> new NotFoundException("run " + runId + " not found"));
    }

    /** The run's stored chain head: hash of the last event and the number of events. */
    public record Anchor(String hash, int count) {}
}
