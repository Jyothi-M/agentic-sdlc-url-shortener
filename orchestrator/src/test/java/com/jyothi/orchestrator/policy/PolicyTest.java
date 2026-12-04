package com.jyothi.orchestrator.policy;

import static org.assertj.core.api.Assertions.assertThat;

import com.jyothi.orchestrator.gate.Finding;
import com.jyothi.orchestrator.workspace.AddedLine;
import com.jyothi.orchestrator.workspace.ChangeType;
import com.jyothi.orchestrator.workspace.Diff;
import com.jyothi.orchestrator.workspace.FileChange;
import com.jyothi.orchestrator.workspace.fake.FakeWorkspace;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Every guardrail on fixture diffs: no git, no Spring. */
class PolicyTest {

    static final String MIGRATIONS = "service/src/main/resources/db/migration";
    static final List<String> BASE_MIGRATIONS = List.of(MIGRATIONS + "/V1__create_links.sql", MIGRATIONS + "/V2__index.sql");

    static PolicyInput input(List<String> writeScope, Map<String, String> base, Map<String, String> head,
                             Set<String> declared, int maxDiff, FileChange... changes) {
        return new PolicyInput(new Diff("base", "head", List.of(changes)), writeScope, List.of("service/**"),
                p -> Optional.ofNullable(base.get(p)), p -> Optional.ofNullable(head.get(p)), BASE_MIGRATIONS,
                declared, maxDiff, MIGRATIONS, "service/pom.xml");
    }

    static PolicyInput input(FileChange... changes) {
        return input(List.of(), Map.of(), Map.of(), Set.of(), 1500, changes);
    }

    static List<String> rules(List<Finding> findings) {
        return findings.stream().map(f -> f.rule() + "@" + f.location()).toList();
    }

    @Test
    void allowedPaths() {
        AllowedPathsPolicy p = new AllowedPathsPolicy();
        assertThat(p.evaluate(input(FileChange.added("service/src/main/java/A.java", "class A {}\n")))).isEmpty();
        assertThat(rules(p.evaluate(input(FileChange.added("README.md", "x\n")))))
                .containsExactly("allowed-paths@README.md");
        assertThat(rules(p.evaluate(input(FileChange.renamed(".github/workflows/ci.yml", "service/ci.yml")))))
                .containsExactly("allowed-paths@.github/workflows/ci.yml");
        assertThat(rules(p.evaluate(input(FileChange.symlink("service/escape", "../orchestrator/pom.xml")))))
                .containsExactly("allowed-paths@service/escape");
        assertThat(p.evaluate(input(FileChange.symlink("service/docs/link.md", "../README.md")))).isEmpty();
        assertThat(p.evaluate(input(FileChange.symlink("service/abs", "/etc/passwd")))).hasSize(1);
        assertThat(p.hard()).isTrue();
    }

    @Test
    void writeScope() {
        WriteScopePolicy p = new WriteScopePolicy();
        PolicyInput ok = input(List.of("service/**/*.md", "service/docs/**"), Map.of(), Map.of(), Set.of(), 1500,
                FileChange.added("service/README.md", "x\n"), FileChange.added("service/docs/a/b.txt", "x\n"));
        assertThat(p.evaluate(ok)).isEmpty();
        PolicyInput bad = input(List.of("service/src/test/**"), Map.of(), Map.of(), Set.of(), 1500,
                FileChange.added("service/src/main/java/A.java", "x\n"));
        assertThat(rules(p.evaluate(bad))).containsExactly("write-scope@service/src/main/java/A.java");
    }

    @Test
    void appliedMigrationsAreNeverEdited() {
        AppliedMigrationsPolicy p = new AppliedMigrationsPolicy();
        assertThat(rules(p.evaluate(input(FileChange.modified(BASE_MIGRATIONS.get(0), List.of(new AddedLine(1, "x")), 1)))))
                .containsExactly("no-applied-migration-edits@" + BASE_MIGRATIONS.get(0));
        assertThat(p.evaluate(input(FileChange.deleted(BASE_MIGRATIONS.get(1), 1)))).hasSize(1);
        assertThat(p.evaluate(input(FileChange.renamed(BASE_MIGRATIONS.get(1), MIGRATIONS + "/V9__x.sql")))).hasSize(1);
        assertThat(p.evaluate(input(FileChange.added(MIGRATIONS + "/V3__add_expiry.sql", "alter table link add x int;\n")))).isEmpty();
        assertThat(p.evaluate(input(FileChange.added(MIGRATIONS + "/V2__sneaky.sql", "x\n")))).singleElement()
                .extracting(Finding::message).asString().contains("greater than the highest applied version 2");
        assertThat(p.evaluate(input(FileChange.added(MIGRATIONS + "/add_expiry.sql", "x\n")))).singleElement()
                .extracting(Finding::message).asString().contains("V<n>__*.sql");
        assertThat(p.evaluate(input(FileChange.modified("service/src/main/java/A.java", List.of(), 1)))).isEmpty();
    }

    @Test
    void secretsAreReportedByRuleAndLocationNeverByValue() {
        SecretsPolicy p = new SecretsPolicy();
        String content = String.join("\n",
                "spring:",
                "  key: sk-ant-api03-AbCdEfGhIjKlMnOpQrStUvWx",
                "  aws: AKIAABCDEFGHIJKLMNOP",
                "  token: ghp_abcdefghijklmnopqrstuvwxyz0123456789AB",
                "-----BEGIN RSA PRIVATE KEY-----",
                "  password: hunter2hunter2", // low entropy: not flagged
                "  password: ${DB_PASSWORD}", // placeholder: not flagged
                "  api_key = 'q9X!vL2#mZ8@tR4%'",
                "");
        List<Finding> findings = p.evaluate(input(FileChange.added("service/src/main/resources/application.yml", content)));
        assertThat(rules(findings)).containsExactly(
                "no-secrets@service/src/main/resources/application.yml:2",
                "no-secrets@service/src/main/resources/application.yml:3",
                "no-secrets@service/src/main/resources/application.yml:4",
                "no-secrets@service/src/main/resources/application.yml:5",
                "no-secrets@service/src/main/resources/application.yml:8");
        assertThat(findings.toString()).doesNotContain("AbCdEf", "AKIAABCD", "ghp_abc", "q9X!");
        assertThat(rules(p.evaluate(input(FileChange.added("service/.env", "A=b\n"))))).containsExactly("no-secrets@service/.env");
        assertThat(p.evaluate(input(FileChange.added("service/.env.example", "A=\n")))).isEmpty();
    }

    @Test
    void diffSizeIsSoft() {
        DiffSizePolicy p = new DiffSizePolicy();
        FileChange big = FileChange.added("service/A.java", "x\n".repeat(11));
        assertThat(p.evaluate(input(List.of(), Map.of(), Map.of(), Set.of(), 10, big))).singleElement()
                .extracting(Finding::message).asString().contains("11 changed lines").contains("smaller");
        assertThat(p.evaluate(input(List.of(), Map.of(), Map.of(), Set.of(), 11, big))).isEmpty();
        assertThat(p.hard()).isFalse();
    }

    @Test
    void newDependenciesAreComparedWithTheBasePomAndDeclarations() {
        String base = FakeWorkspace.pom(List.of("org.postgresql:postgresql"));
        String head = FakeWorkspace.pom(List.of("org.postgresql:postgresql", "com.google.guava:guava", "io.x:y"))
                .replace("<project>", "<project><dependencyManagement><dependencies><dependency><groupId>m</groupId>"
                        + "<artifactId>managed</artifactId></dependency></dependencies></dependencyManagement>");
        PolicyInput in = input(List.of(), Map.of("service/pom.xml", base), Map.of("service/pom.xml", head),
                Set.of("io.x:y"), 1500, new FileChange(ChangeType.MODIFIED, "service/pom.xml", null, List.of(), 0, null));
        assertThat(NewDependencies.added(in)).containsExactly("com.google.guava:guava", "io.x:y");
        assertThat(NewDependencies.undeclared(in)).containsExactly("com.google.guava:guava");
    }
}
