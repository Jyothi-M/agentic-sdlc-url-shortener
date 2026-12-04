package com.jyothi.orchestrator.it;

import static org.assertj.core.api.Assertions.assertThat;

import com.jyothi.orchestrator.artifact.DecisionType;
import com.jyothi.orchestrator.common.Json;
import com.jyothi.orchestrator.run.RunState;
import com.jyothi.orchestrator.run.RunViews.RunView;
import com.jyothi.orchestrator.run.StageState;
import com.jyothi.orchestrator.workspace.fake.FakeWorkspace;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** R11: hard violations fail without retry or fallback; an undeclared dependency needs a human. */
class PolicyIT extends EngineITBase {

    private static final String POM_WITH_GUAVA = FakeWorkspace.pom(List.of("org.springframework.boot:spring-boot-starter-web",
            "org.postgresql:postgresql", "org.flywaydb:flyway-core", "com.google.guava:guava"));

    private RunView hardFailure(String path, String content) {
        scripts.script("implementation").writeFile(path, content);
        UUID id = start("Links should be able to expire");
        RunView run = settleTo(id, RunState.FAILED);
        assertThat(stage(run, "implementation").attempts()).hasSize(1); // no retry, no fallback
        assertThat(stage(run, "implementation").attempts().get(0).failureReason()).contains("exit gate");
        assertThat(decisions.all(id)).anyMatch(d -> d.type() == DecisionType.POLICY_VIOLATION);
        assertThat(run.stateReason()).contains("hard policy violation");
        return run;
    }

    @Test
    void changeOutsideServiceIsAHardFailure() {
        RunView run = hardFailure("README.md", "# rewritten by an agent\n");
        assertThat(stage(run, "implementation").attempts().get(0).findings().toString()).contains("allowed-paths", "README.md");
    }

    @Test
    void editingAnAppliedMigrationIsAHardFailure() {
        RunView run = hardFailure("service/src/main/resources/db/migration/V1__create_links.sql", "drop table link;\n");
        assertThat(stage(run, "implementation").attempts().get(0).findings().toString()).contains("no-applied-migration-edits");
    }

    @Test
    void secretsAreAHardFailureAndTheValueIsNeverStored() {
        String secret = "sk-ant-api03-AbCdEfGhIjKlMnOpQrStUvWxYz0123456789";
        RunView run = hardFailure("service/src/main/resources/application.yml", "anthropic:\n  key: " + secret + "\n");
        assertThat(stage(run, "implementation").attempts().get(0).findings().toString())
                .contains("anthropic-key", "application.yml:2");
        String everything = jdbc.sql("select string_agg(payload::text, '') from audit_event where run_id = ?")
                .param(run.id()).query(String.class).single()
                + jdbc.sql("select coalesce(string_agg(content::text, ''), '') from artifact_version where run_id = ?")
                .param(run.id()).query(String.class).single()
                + jdbc.sql("select coalesce(string_agg(coalesce(findings::text, '') || coalesce(failure_reason, ''), ''), '') from stage_attempt where run_id = ?")
                .param(run.id()).query(String.class).single();
        assertThat(everything).doesNotContain("AbCdEfGhIj");
    }

    @Test
    void undeclaredNewDependencyWaitsForApprovalAtPolicyScan() {
        scripts.script("implementation").writeFile("service/pom.xml", POM_WITH_GUAVA);
        UUID id = start("Links should be able to expire");
        RunView waiting = settleTo(id, RunState.AWAITING_APPROVAL);
        assertThat(waiting.pendingCheckpoint().stageId()).isEqualTo("policy-scan");
        assertThat(stage(waiting, "join").state()).isEqualTo(StageState.PENDING);
        assertThat(artifacts.latest(id, "policy-report").orElseThrow().content().path("undeclaredDependencies").toString())
                .contains("com.google.guava:guava");

        approve(id, "policy-scan");
        assertThat(settleTo(id, RunState.AWAITING_APPROVAL).pendingCheckpoint().stageId()).isEqualTo("final-approval");
    }

    @Test
    void dependencyDeclaredInAnApprovedDesignNeedsNoSecondApproval() {
        var report = Json.object();
        report.putObject("highImpact").put("schemaMigration", false).put("security", false).put("newDependency", true);
        report.putArray("declaredDependencies").add("com.google.guava:guava");
        scripts.script("impact-analysis").produce("impact-report", report);
        scripts.script("implementation").writeFile("service/pom.xml", POM_WITH_GUAVA);
        UUID id = start("Links should be able to expire");
        assertThat(settleTo(id, RunState.AWAITING_APPROVAL).pendingCheckpoint().stageId()).isEqualTo("design-approval");
        approve(id, "design-approval");
        RunView run = settleTo(id, RunState.AWAITING_APPROVAL);
        assertThat(run.pendingCheckpoint().stageId()).isEqualTo("final-approval");
        assertThat(stage(run, "policy-scan").state()).isEqualTo(StageState.SUCCEEDED);
    }

    @Test
    void writingOutsideTheStageWriteScopeIsAHardFailure() {
        scripts.script("docs").writeFile("service/src/main/java/com/jyothi/shortener/Sneaky.java", "class Sneaky {}\n");
        UUID id = start("Links should be able to expire");
        RunView run = settleTo(id, RunState.FAILED);
        assertThat(stage(run, "docs").attempts()).hasSize(1);
        assertThat(stage(run, "docs").attempts().get(0).findings().toString()).contains("write-scope");
    }
}
