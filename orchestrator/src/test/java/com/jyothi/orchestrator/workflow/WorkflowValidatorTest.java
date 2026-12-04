package com.jyothi.orchestrator.workflow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class WorkflowValidatorTest {

    static final WorkflowCatalog CATALOG = new WorkflowCatalog(
            Set.of("claude-code-analysis", "claude-code", "claude-code-conservative", "builtin:merge",
                    "builtin:mvn-verify", "builtin:policy-scan", "a"),
            gate -> gate.startsWith("artifact-present:") || gate.startsWith("schema-valid:") || Set.of(
                    "requirement-present", "no-open-clarifications", "design-approved-or-skipped", "worktree-clean",
                    "policy:allowed-paths", "policy:no-applied-migration-edits", "policy:no-secrets",
                    "policy:max-diff-size", "builtin:compiles", "policy:write-scope", "policy:no-violations",
                    "merged-cleanly", "build-green", "policy-clean", "pr-open", "g").contains(gate),
            Set.of("none", "reset-worktree", "drop-worktree", "close-pr-and-delete-branch"),
            Set.of("builtin:open-draft-pr"),
            List.of("service/**"));

    static WorkflowDefinition sdlc() throws Exception {
        try (InputStream in = WorkflowValidatorTest.class.getResourceAsStream("/workflows/sdlc.yml")) {
            return WorkflowParser.parse(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    private static List<String> errors(String stages) {
        return WorkflowValidator.validate(WorkflowParser.parse("name: t\nversion: 1\nstages:\n" + stages), CATALOG);
    }

    @Test
    void theShippedWorkflowIsValidWithDefaultsMerged() throws Exception {
        WorkflowDefinition wf = sdlc();
        assertThat(WorkflowValidator.validate(wf, CATALOG)).isEmpty();
        assertThat(wf.stage("intake").retry()).isEqualTo(new RetryPolicy(3, Duration.ofSeconds(2), 2.0, Duration.ofSeconds(30)));
        assertThat(wf.stage("policy-scan").retry().maxAttempts()).isEqualTo(1);
        assertThat(wf.stage("policy-scan").retry().initialBackoff()).isEqualTo(Duration.ofSeconds(2)); // merged from defaults
        assertThat(wf.stage("design-approval").timeout()).isEqualTo(Duration.ofDays(7));
        assertThat(wf.stage("validation").replanFrom()).isEqualTo("implementation");
        assertThat(wf.stage("final-approval").feedbackArtifact()).isEqualTo("release-feedback");
        assertThat(wf.stage("policy-scan").feedbackArtifact()).isEqualTo("policy-scan-feedback");
        assertThat(wf.topologicalOrder()).startsWith("intake").endsWith("final-approval");
    }

    @Test
    void reportsEveryKindOfError() {
        assertThat(errors("""
                  - { id: a, agent: a }
                  - { id: a, agent: a }
                """)).contains("duplicate stage id: a");
        assertThat(errors("  - { id: a, agent: a, dependsOn: [ ghost ] }\n")).contains("stage a: unknown dependency ghost");
        assertThat(errors("  - { id: a, agent: nobody }\n")).contains("stage a: unknown agent nobody");
        assertThat(errors("  - { id: a, agent: a, fallbackAgent: nobody }\n")).contains("stage a: unknown fallbackAgent nobody");
        assertThat(errors("  - { id: a, agent: a, exitGates: [ nope ] }\n")).contains("stage a: unknown gate nope");
        assertThat(errors("  - { id: a, agent: a, rollback: explode }\n")).contains("stage a: unknown rollback action explode");
        assertThat(errors("  - { id: a, agent: a, writeScope: [ \"orchestrator/**\" ] }\n"))
                .anyMatch(e -> e.contains("writeScope orchestrator/** is not inside"));
        assertThat(errors("  - { id: a, agent: none }\n")).anyMatch(e -> e.contains("does nothing"));
    }

    @Test
    void rejectsCyclesAndMultipleEntries() {
        assertThat(errors("""
                  - { id: a, agent: a }
                  - { id: b, agent: a, dependsOn: [ a, c ] }
                  - { id: c, agent: a, dependsOn: [ b ] }
                """)).anyMatch(e -> e.startsWith("dependency cycle among [b, c]"));
        assertThat(errors("""
                  - { id: a, agent: a }
                  - { id: b, agent: a }
                """)).anyMatch(e -> e.contains("exactly one entry stage"));
    }

    @Test
    void reworkTargetsAndReplanSourcesMustBeAncestors() {
        assertThat(errors("""
                  - { id: a, agent: a }
                  - { id: b, agent: a, dependsOn: [ a ], reworkTarget: c }
                  - { id: c, agent: a, dependsOn: [ a ], onFailure: { replanFrom: b } }
                """)).contains("stage b: reworkTarget c must be an ancestor", "stage c: onFailure.replanFrom b must be an ancestor");
    }

    @Test
    void malformedYamlFailsToParse() {
        assertThatThrownBy(() -> WorkflowParser.parse("name: t\nversion: 1\nstages: []\n")).hasMessageContaining("no stages");
        assertThatThrownBy(() -> WorkflowParser.parse("version: 1\n")).hasMessageContaining("name");
        assertThatThrownBy(() -> WorkflowParser.parse("name: t\nversion: 1\nstages:\n  - { id: a, requiresApproval: sometimes }\n"))
                .hasMessageContaining("stage a").hasMessageContaining("requiresApproval");
    }

    @Test
    void replanAffectsTheRootAndItsDescendantsOnly() throws Exception {
        WorkflowDefinition wf = sdlc();
        assertThat(wf.descendantsInclusive("design")).containsExactly("design", "design-approval", "implementation",
                "tests", "docs", "policy-scan", "join", "validation", "release-readiness", "final-approval");
        assertThat(wf.descendantsInclusive("validation")).containsExactly("validation", "release-readiness", "final-approval");
        assertThat(wf.ancestors("join")).contains("tests", "docs", "policy-scan", "implementation", "intake");
    }

    @Test
    void sameSourceSameHash() throws Exception {
        assertThat(sdlc().sha256()).isEqualTo(sdlc().sha256()).hasSize(64);
    }
}
