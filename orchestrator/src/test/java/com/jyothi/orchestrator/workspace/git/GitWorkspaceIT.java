package com.jyothi.orchestrator.workspace.git;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jyothi.orchestrator.testsupport.GitFixture;
import com.jyothi.orchestrator.workspace.ChangeType;
import com.jyothi.orchestrator.workspace.CommandResult;
import com.jyothi.orchestrator.workspace.Diff;
import com.jyothi.orchestrator.workspace.FileChange;
import com.jyothi.orchestrator.workspace.MergeOutcome;
import com.jyothi.orchestrator.workspace.PullRequestInfo;
import com.jyothi.orchestrator.workspace.Workspace;
import com.jyothi.orchestrator.workspace.WorkspaceHandle;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * {@link GitWorkspace} against a throwaway repository with a local bare remote, a stub {@code mvnw} and a stub
 * {@code gh}: no network, no real GitHub.
 */
class GitWorkspaceIT {

    @TempDir
    Path tmp;

    private GitFixture fx;
    private GitWorkspace ws;
    private final UUID run = UUID.fromString("0a1b2c3d-0000-4000-8000-000000000001");
    private final String branch = "sdlc/0a1b2c3d-links-expire";

    @BeforeEach
    void setUp() {
        fx = GitFixture.create(tmp);
        ws = new GitWorkspace(fx.target(), fx.git(), fx.github());
    }

    private String commitFile(String stage, String base, String path, String content) {
        WorkspaceHandle h = ws.open(run, stage, 1, 1, base);
        ws.writeFile(h, path, content);
        return ws.commit(h, "sdlc " + run + ": " + stage);
    }

    @Test
    void attemptWorktreeBranchesFromTheBaseTagOutsideTheRepository() throws Exception {
        WorkspaceHandle h = ws.open(run, "implementation", 1, 1, GitFixture.BASE_TAG);

        Path dir = ws.directory(h).orElseThrow();
        assertThat(dir).startsWith(fx.worktrees);
        assertThat(dir.startsWith(fx.repo)).isFalse();
        assertThat(h.baseRef()).isEqualTo(fx.sha(GitFixture.BASE_TAG));
        assertThat(ws.isClean(h)).isTrue();
        assertThat(Files.readString(dir.resolve("service/README.md"))).contains("URL shortener");

        ws.writeFile(h, "service/src/main/java/com/jyothi/shortener/Expiry.java", "class Expiry {\n}\n");
        assertThat(ws.isClean(h)).isFalse();
        Diff pending = ws.diff(h);
        assertThat(pending.changes()).singleElement().satisfies(c -> {
            assertThat(c.type()).isEqualTo(ChangeType.ADDED);
            assertThat(c.addedLines()).extracting(l -> l.number() + ":" + l.text()).containsExactly("1:class Expiry {", "2:}");
        });

        String commit = ws.commit(h, "sdlc: implementation");
        assertThat(fx.sha(commit)).isEqualTo(commit);
        assertThat(GitFixture.run(fx.repo, "git", "for-each-ref", "refs/sdlc/")).contains(commit, run + "/implementation-g1-a1");
        // the orchestrator's own checkout is untouched
        assertThat(GitFixture.run(fx.repo, "git", "status", "--porcelain")).isBlank();
        assertThat(fx.sha("HEAD")).isEqualTo(fx.sha(GitFixture.BASE_TAG));

        // a retry of the same attempt starts from a fresh worktree
        WorkspaceHandle again = ws.open(run, "implementation", 1, 1, GitFixture.BASE_TAG);
        assertThat(ws.isClean(again)).isTrue();
    }

    @Test
    void writesCannotEscapeTheWorktree() {
        WorkspaceHandle h = ws.open(run, "docs", 1, 1, GitFixture.BASE_TAG);
        assertThatThrownBy(() -> ws.writeFile(h, "../../outside.txt", "x")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ws.writeFile(h, ".git/config", "x")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void parallelWorktreesMergeInAFixedOrderOntoTheRunBranch() {
        String impl = commitFile("implementation", GitFixture.BASE_TAG, "service/src/main/java/A.java", "class A {}\n");

        // tests and docs work at the same time, each in its own worktree from the implementation commit
        CompletableFuture<String> tests = CompletableFuture.supplyAsync(() ->
                commitFile("tests", impl, "service/src/test/java/ATest.java", "class ATest {}\n"));
        CompletableFuture<String> docs = CompletableFuture.supplyAsync(() ->
                commitFile("docs", impl, "service/docs/a.md", "# A\n"));
        List<String> commits = List.of(tests.join(), docs.join());

        MergeOutcome merged = ws.merge(run, "join", 1, branch, impl, commits, "sdlc " + run + ": join");

        assertThat(merged.clean()).isTrue();
        assertThat(ws.diff(GitFixture.BASE_TAG, merged.commit()).changes()).extracting(FileChange::path)
                .containsExactly("service/docs/a.md", "service/src/main/java/A.java", "service/src/test/java/ATest.java");
        assertThat(fx.sha(branch)).isEqualTo(merged.commit());
        assertThat(GitFixture.run(fx.repo, "git", "log", "--format=%s", "-2", branch))
                .contains("(2/2: " + commits.get(1).substring(0, 10) + ")");

        // a re-run of the join (a re-plan) resets the run branch and merges again
        MergeOutcome again = ws.merge(run, "join", 2, branch, impl, commits, "sdlc " + run + ": join");
        assertThat(again.clean()).isTrue();
        assertThat(fx.sha(branch)).isEqualTo(again.commit());
    }

    @Test
    void overlappingChangesAreAConflict() {
        String impl = commitFile("implementation", GitFixture.BASE_TAG, "service/README.md", "# Service\n");
        String tests = commitFile("tests", impl, "service/src/test/java/ATest.java", "class ATest {}\n");
        String docs = commitFile("docs", impl, "service/src/test/java/ATest.java", "class Other {}\n");

        MergeOutcome conflict = ws.merge(run, "join", 1, branch, impl, List.of(tests, docs), "join");

        assertThat(conflict.clean()).isFalse();
        assertThat(conflict.commit()).isNull();
        assertThat(conflict.conflicts()).singleElement().asString().startsWith("service/src/test/java/ATest.java");
        Path mergeDir = fx.worktrees.resolve(run + "/merge-join-g1");
        assertThat(GitFixture.run(mergeDir, "git", "status", "--porcelain")).isBlank(); // merge aborted, nothing half-done
    }

    @Test
    void diffComesFromGitWithLineNumbersDeletionsRenamesAndSymlinks() throws Exception {
        WorkspaceHandle h = ws.open(run, "implementation", 1, 1, GitFixture.BASE_TAG);
        Path dir = ws.directory(h).orElseThrow();
        ws.writeFile(h, "service/src/main/java/com/jyothi/shortener/ShortenerApplication.java",
                "package com.jyothi.shortener;\n\nclass ShortenerApplication {\n    void start() {}\n}\n");
        ws.writeFile(h, "service/src/main/resources/db/migration/V1__create_links.sql", "create table link (id uuid);\n");
        ws.deleteFile(h, "service/src/main/resources/db/migration/V2__add_link_index.sql");
        Files.move(dir.resolve("service/README.md"), dir.resolve("service/OVERVIEW.md"));
        Files.createSymbolicLink(dir.resolve("service/escape"), Path.of("../../etc"));
        String head = ws.commit(h, "mixed change");

        Diff diff = ws.diff(GitFixture.BASE_TAG, head);

        assertThat(diff.changes()).extracting(c -> c.type() + " " + c.path()).containsExactly(
                "RENAMED service/OVERVIEW.md",
                "ADDED service/escape",
                "MODIFIED service/src/main/java/com/jyothi/shortener/ShortenerApplication.java",
                "MODIFIED service/src/main/resources/db/migration/V1__create_links.sql",
                "DELETED service/src/main/resources/db/migration/V2__add_link_index.sql");
        FileChange java = diff.changes().get(2);
        assertThat(java.addedLines()).extracting(l -> l.number() + ":" + l.text()).containsExactly("4:    void start() {}");
        assertThat(java.deletedLines()).isEqualTo(1);
        assertThat(diff.changes().get(0).oldPath()).isEqualTo("service/README.md");
        assertThat(diff.changes().get(1).symlinkTarget()).isEqualTo("../../etc");
        assertThat(diff.changes().get(4).deletedLines()).isEqualTo(1);

        assertThat(ws.listFiles(GitFixture.BASE_TAG, "service/src/main/resources/db/migration")).containsExactly(
                "service/src/main/resources/db/migration/V1__create_links.sql",
                "service/src/main/resources/db/migration/V2__add_link_index.sql");
        assertThat(ws.readFile(GitFixture.BASE_TAG, "service/pom.xml")).get().asString().contains("postgresql");
        assertThat(ws.readFile(head, "service/README.md")).isEmpty();
    }

    @Test
    void compileAndVerifyRunTheModulesMavenWrapperAndReportFailures() {
        WorkspaceHandle h = ws.open(run, "implementation", 1, 1, GitFixture.BASE_TAG);
        assertThat(ws.compile(h).success()).isTrue();

        String green = commitFile("tests", GitFixture.BASE_TAG, "service/src/test/java/ATest.java", "class ATest {}\n");
        MergeOutcome merged = ws.merge(run, "join", 1, branch, GitFixture.BASE_TAG, List.of(green), "join");
        CommandResult ok = ws.verify(run, merged.commit());
        assertThat(ok.success()).isTrue();
        assertThat(ok.summary()).contains("BUILD SUCCESS", "Tests run: 3");

        String red = commitFile("docs", GitFixture.BASE_TAG, "service/FAIL_BUILD",
                "LinkExpiryTest.expired:42 expected 410 but was 302\n");
        CommandResult failed = ws.verify(run, red); // not at a merge worktree: a temporary checkout is used and removed
        assertThat(failed.success()).isFalse();
        assertThat(failed.summary()).contains("BUILD FAILURE");
        assertThat(failed.failures()).contains("LinkExpiryTest.expired:42 expected 410 but was 302");
        assertThat(fx.worktrees.resolve(run.toString())).isDirectoryNotContaining("glob:**/verify-*");
    }

    @Test
    void pushOpensOneDraftPrAndFinalApprovalMarksItReady() {
        String commit = commitFile("implementation", GitFixture.BASE_TAG, "service/A.java", "class A {}\n");
        MergeOutcome merged = ws.merge(run, "join", 1, branch, GitFixture.BASE_TAG, List.of(commit), "join");

        PullRequestInfo pr = ws.pushAndOpenDraftPr(run, branch, merged.commit(), "sdlc: links expire", "body with checklist");
        PullRequestInfo again = ws.pushAndOpenDraftPr(run, branch, merged.commit(), "sdlc: links expire", "body");

        assertThat(pr).isEqualTo(again);
        assertThat(pr.draft()).isTrue();
        assertThat(pr.number()).isEqualTo(7);
        assertThat(fx.remoteSha(branch)).isEqualTo(merged.commit());
        assertThat(fx.remoteSha("main")).isEqualTo(fx.sha(GitFixture.BASE_TAG)); // main is never touched
        assertThat(fx.ghCalls()).filteredOn(c -> c.startsWith("pr create")).singleElement().asString()
                .contains("--draft", "--base main", "--head " + branch, "--title sdlc: links expire");
        assertThat(fx.prBody()).isEqualTo("body with checklist");

        // gh prints a hint on stderr (see GitFixture): PR lookup and ready must parse stdout only
        ws.markReadyForReview(run, pr);
        assertThat(fx.ghCalls()).contains("pr view 7 --json number,url,isDraft,state", "pr ready 7");
        assertThat(fx.ghCalls()).noneMatch(c -> c.contains("merge"));
    }

    @Test
    void refusesToWriteBranchesOutsideTheRunPrefix() {
        String commit = commitFile("implementation", GitFixture.BASE_TAG, "service/A.java", "class A {}\n");
        assertThatThrownBy(() -> ws.pushAndOpenDraftPr(run, "main", commit, "t", "b"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ws.merge(run, "join", 1, "feature/x", GitFixture.BASE_TAG, List.of(commit), "m"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(fx.remoteBranches()).containsExactly("main");
    }

    @Test
    void rollbackClosesThePrDeletesBranchesAndDropsWorktreesIdempotently() {
        String impl = commitFile("implementation", GitFixture.BASE_TAG, "service/A.java", "class A {}\n");
        String tests = commitFile("tests", impl, "service/src/test/java/ATest.java", "class ATest {}\n");
        MergeOutcome merged = ws.merge(run, "join", 1, branch, impl, List.of(tests), "join");
        ws.pushAndOpenDraftPr(run, branch, merged.commit(), "t", "b");
        assertThat(fx.remoteBranches()).contains(branch);

        // reverse topological order, as the engine runs them; then all of them again
        for (int round = 0; round < 2; round++) {
            ws.compensate(run, "release-readiness", 1, Workspace.CLOSE_PR_AND_DELETE_BRANCH);
            ws.compensate(run, "join", 1, Workspace.RESET_WORKTREE);
            ws.compensate(run, "tests", 1, Workspace.DROP_WORKTREE);
            ws.compensate(run, "implementation", 1, Workspace.RESET_WORKTREE);
        }

        assertThat(fx.ghCalls()).filteredOn(c -> c.startsWith("pr close 7")).hasSize(1);
        assertThat(fx.remoteBranches()).containsExactly("main");
        assertThat(GitFixture.run(fx.repo, "git", "branch", "--list", "sdlc/*")).isBlank();
        assertThat(GitFixture.run(fx.repo, "git", "for-each-ref", "refs/sdlc/")).isBlank();
        assertThat(GitFixture.run(fx.repo, "git", "worktree", "list")).doesNotContain(fx.worktrees.toString());
        assertThat(fx.worktrees.resolve(run.toString())).isEmptyDirectory();
    }

    @Test
    void readOnlyCheckoutForAnalysisAgentsIsReused() {
        Path first = ws.checkout(run, GitFixture.BASE_TAG).orElseThrow();
        Path second = ws.checkout(run, GitFixture.BASE_TAG).orElseThrow();
        assertThat(first).isEqualTo(second).isDirectory();
        assertThat(first.resolve("service/pom.xml")).exists();
    }

    @Test
    void worktreeRootInsideTheRepositoryIsRejected() {
        var target = new com.jyothi.orchestrator.common.AppProperties.Target(fx.repo.toString(), GitFixture.BASE_TAG,
                List.of("service/**"), "service", fx.repo.resolve("wt").toString(), "sdlc/");
        assertThatThrownBy(() -> new GitWorkspace(target, fx.git(), fx.github()))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("outside");
    }
}
