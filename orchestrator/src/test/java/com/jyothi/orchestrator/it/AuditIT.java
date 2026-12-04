package com.jyothi.orchestrator.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jyothi.orchestrator.audit.AuditChain;
import com.jyothi.orchestrator.run.RunState;
import java.sql.Connection;
import java.sql.Statement;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** R12: the chain is verifiable; the trigger blocks UPDATE/DELETE; tampering and truncation are detected. */
class AuditIT extends EngineITBase {

    @Autowired
    DataSource dataSource;

    private UUID finishedRun() {
        UUID id = start("Links should be able to expire");
        settleTo(id, RunState.AWAITING_APPROVAL);
        approve(id, "final-approval");
        settleTo(id, RunState.SUCCEEDED);
        return id;
    }

    /** As a superuser with triggers disabled for the session, i.e. an attacker with database access. */
    private void asSuperuser(String sql) throws Exception {
        try (Connection c = dataSource.getConnection(); Statement st = c.createStatement()) {
            st.execute("set session_replication_role = replica");
            st.execute(sql);
            st.execute("set session_replication_role = origin");
        }
    }

    @Test
    void appendOnlyTriggerBlocksUpdateAndDelete() {
        UUID id = finishedRun();
        assertThatThrownBy(() -> jdbc.sql("update audit_event set actor = 'x' where run_id = ?").param(id).update())
                .hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbc.sql("delete from audit_event where run_id = ?").param(id).update())
                .hasMessageContaining("append-only");
        assertThat(audit.verify(id).valid()).isTrue();
    }

    @Test
    void tamperingWithARowIsReportedAtItsSeq() throws Exception {
        UUID id = finishedRun();
        AuditChain.Verification before = audit.verify(id);
        assertThat(before.valid()).isTrue();
        assertThat(before.events()).isGreaterThan(50);

        asSuperuser("update audit_event set actor = 'human:mallory' where run_id = '" + id + "' and seq = 7");
        AuditChain.Verification after = audit.verify(id);
        assertThat(after.valid()).isFalse();
        assertThat(after.firstInvalidSeq()).isEqualTo(7);
    }

    @Test
    void deletingTheLastEventIsCaughtByTheRunAnchor() throws Exception {
        UUID id = finishedRun();
        int count = audit.verify(id).events();
        asSuperuser("delete from audit_event where run_id = '" + id + "' and seq = " + count);
        AuditChain.Verification after = audit.verify(id);
        assertThat(after.valid()).isFalse();
        assertThat(after.events()).isEqualTo(count - 1);
        assertThat(after.firstInvalidSeq()).isEqualTo(count);
        assertThat(after.reason()).contains("anchor");
    }
}
