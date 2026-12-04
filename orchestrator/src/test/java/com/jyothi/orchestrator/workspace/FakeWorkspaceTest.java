package com.jyothi.orchestrator.workspace;

import static org.assertj.core.api.Assertions.assertThat;

import com.jyothi.orchestrator.workspace.fake.FakeWorkspace;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class FakeWorkspaceTest {

    final FakeWorkspace ws = new FakeWorkspace("v1.1-layer1");
    final UUID run = UUID.randomUUID();

    private String commit(String stage, String base, String path, String content) {
        WorkspaceHandle h = ws.open(run, stage, 1, 1, base);
        assertThat(ws.isClean(h)).isTrue();
        ws.writeFile(h, path, content);
        assertThat(ws.diff(h).changes()).extracting(FileChange::path).containsExactly(path);
        return ws.commit(h, stage);
    }

    @Test
    void disjointChangesMergeInOrderAndOverlappingOnesConflict() {
        String impl = commit("implementation", "v1.1-layer1", "service/src/main/java/A.java", "class A {}\n");
        String tests = commit("tests", impl, "service/src/test/java/ATest.java", "class ATest {}\n");
        String docs = commit("docs", impl, "service/docs/a.md", "# A\n");
        MergeOutcome merged = ws.merge(run, "join", 1, "sdlc/test", impl, List.of(tests, docs), "join");
        assertThat(merged.clean()).isTrue();
        assertThat(ws.diff("v1.1-layer1", merged.commit()).changes()).extracting(FileChange::path)
                .containsExactly("service/docs/a.md", "service/src/main/java/A.java", "service/src/test/java/ATest.java");

        String other = commit("docs", impl, "service/src/test/java/ATest.java", "class Other {}\n");
        MergeOutcome conflict = ws.merge(run, "join", 1, "sdlc/test", impl, List.of(tests, other), "join");
        assertThat(conflict.clean()).isFalse();
        assertThat(conflict.conflicts()).singleElement().asString().startsWith("service/src/test/java/ATest.java");
    }

    @Test
    void lineDiffCountsAddedAndDeletedLines() {
        WorkspaceHandle h = ws.open(run, "implementation", 1, 1, "v1.1-layer1");
        ws.writeFile(h, "service/README.md", "# URL shortener service\nnew line\n");
        FileChange c = ws.diff(h).changes().get(0);
        assertThat(c.type()).isEqualTo(ChangeType.MODIFIED);
        assertThat(c.addedLines()).containsExactly(new AddedLine(2, "new line"));
        assertThat(c.deletedLines()).isZero();
    }

    @Test
    void prAndCompensationsAreIdempotent() {
        String c = commit("implementation", "v1.1-layer1", "service/A.java", "a\n");
        PullRequestInfo first = ws.pushAndOpenDraftPr(run, "sdlc/x", c, "t", "b");
        assertThat(ws.pushAndOpenDraftPr(run, "sdlc/x", c, "t", "b")).isEqualTo(first);
        ws.compensate(run, "release-readiness", 1, Workspace.CLOSE_PR_AND_DELETE_BRANCH);
        ws.compensate(run, "release-readiness", 1, Workspace.CLOSE_PR_AND_DELETE_BRANCH);
        assertThat(ws.log()).containsOnlyOnce("pr:closed:" + first.number());
        assertThat(ws.pullRequest(run)).isEmpty();
    }
}
