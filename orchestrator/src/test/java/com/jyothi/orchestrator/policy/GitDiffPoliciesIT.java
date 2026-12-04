package com.jyothi.orchestrator.policy;

import static org.assertj.core.api.Assertions.assertThat;

import com.jyothi.orchestrator.common.AppProperties;
import com.jyothi.orchestrator.gate.Finding;
import com.jyothi.orchestrator.testsupport.GitFixture;
import com.jyothi.orchestrator.testsupport.TestProps;
import com.jyothi.orchestrator.workspace.Diff;
import com.jyothi.orchestrator.workspace.WorkspaceHandle;
import com.jyothi.orchestrator.workspace.git.GitWorkspace;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** All §11 guardrails evaluated on a real change set: the diff comes from git ({@code base..HEAD}), not a fake. */
class GitDiffPoliciesIT {

    @TempDir
    java.nio.file.Path tmp;

    @Test
    void everyGuardrailSeesTheRealGitDiff() {
        GitFixture fx = GitFixture.create(tmp);
        AppProperties props = TestProps.of(Map.of(
                "app.target.repo-path", fx.repo.toString(),
                "app.target.worktree-root", fx.worktrees.toString(),
                "app.policy.max-diff-lines", "5"));
        GitWorkspace ws = new GitWorkspace(props.target(), fx.git(), fx.github());
        PolicyService policies = new PolicyService(ws, props);

        WorkspaceHandle h = ws.open(UUID.randomUUID(), "implementation", 1, 1, GitFixture.BASE_TAG);
        ws.writeFile(h, "README.md", "# changed outside service/\n");                                    // allowed-paths
        ws.writeFile(h, "service/src/main/resources/db/migration/V1__create_links.sql", "drop table link;\n"); // applied migration
        ws.writeFile(h, "service/src/main/resources/application.yml",
                "github:\n  token: " + "ghp_" + "abcdefghijklmnopqrstuvwxyz0123456789AB" + "\n");              // secret
        ws.writeFile(h, "service/src/main/java/Big.java", "class Big {\n int a;\n int b;\n int c;\n}\n");      // size
        String head = ws.commit(h, "violations");

        Diff diff = ws.diff(h.baseRef(), head);
        List<Finding> findings = policies.evaluate(
                policies.input(diff, h.baseRef(), head, GitFixture.BASE_TAG, List.of("service/src/test/**"), Set.of()), false);

        assertThat(findings).extracting(Finding::rule).contains("allowed-paths", "write-scope",
                "no-applied-migration-edits", "no-secrets", "max-diff-size");
        assertThat(findings).filteredOn(f -> f.rule().equals("no-secrets")).singleElement()
                .satisfies(f -> assertThat(f.location()).isEqualTo("service/src/main/resources/application.yml:2"));
        assertThat(findings.toString()).doesNotContain("ghp_abc");
    }

    @Test
    void newDependencyInThePomIsDetectedFromGit() {
        GitFixture fx = GitFixture.create(tmp);
        AppProperties props = TestProps.of(Map.of("app.target.repo-path", fx.repo.toString(),
                "app.target.worktree-root", fx.worktrees.toString()));
        GitWorkspace ws = new GitWorkspace(props.target(), fx.git(), fx.github());
        PolicyService policies = new PolicyService(ws, props);

        WorkspaceHandle h = ws.open(UUID.randomUUID(), "implementation", 1, 1, GitFixture.BASE_TAG);
        String pom = ws.readFile(h, "service/pom.xml").orElseThrow().replace("  </dependencies>",
                "    <dependency><groupId>com.google.guava</groupId><artifactId>guava</artifactId></dependency>\n  </dependencies>");
        ws.writeFile(h, "service/pom.xml", pom);
        String head = ws.commit(h, "add guava");

        PolicyInput input = policies.input(ws.diff(h.baseRef(), head), h.baseRef(), head, GitFixture.BASE_TAG, List.of(),
                Set.of());
        assertThat(NewDependencies.added(input)).containsExactly("com.google.guava:guava");
        assertThat(NewDependencies.undeclared(input)).containsExactly("com.google.guava:guava");
    }
}
