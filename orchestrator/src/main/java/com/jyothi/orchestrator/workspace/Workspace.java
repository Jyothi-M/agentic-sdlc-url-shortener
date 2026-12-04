package com.jyothi.orchestrator.workspace;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * The target repository, as the engine and built-in actions see it. Every outward effect goes through here, so
 * tests swap in {@code FakeWorkspace} and the git implementation (worktrees, push, draft PR) can follow
 * separately. Implementations must make {@link #pushAndOpenDraftPr} and {@link #compensate} idempotent:
 * they are repeated after a crash.
 */
public interface Workspace {

    String RESET_WORKTREE = "reset-worktree";
    String DROP_WORKTREE = "drop-worktree";
    String CLOSE_PR_AND_DELETE_BRANCH = "close-pr-and-delete-branch";
    List<String> COMPENSATIONS = List.of(RESET_WORKTREE, DROP_WORKTREE, CLOSE_PR_AND_DELETE_BRANCH);

    /** A fresh worktree for one attempt, at {@code baseRef} (a commit or the run's base tag). */
    WorkspaceHandle open(UUID runId, String stageId, int generation, int attempt, String baseRef);

    void writeFile(WorkspaceHandle handle, String path, String content);

    void deleteFile(WorkspaceHandle handle, String path);

    Optional<String> readFile(WorkspaceHandle handle, String path);

    /** No changes relative to the handle's base. */
    boolean isClean(WorkspaceHandle handle);

    /** Uncommitted changes in the worktree relative to its base. */
    Diff diff(WorkspaceHandle handle);

    /** Commits the worktree (the orchestrator commits, never the agent) and returns the commit id. */
    String commit(WorkspaceHandle handle, String message);

    Diff diff(String fromRef, String toRef);

    Optional<String> readFile(String ref, String path);

    List<String> listFiles(String ref, String directory);

    /** Compiles the module in the worktree (the {@code builtin:compiles} gate). */
    CommandResult compile(WorkspaceHandle handle);

    /**
     * The attempt's worktree on disk, for agents that run tools in it (headless Claude Code). Empty for in-memory
     * workspaces.
     */
    default Optional<Path> directory(WorkspaceHandle handle) {
        return Optional.empty();
    }

    /**
     * A read-only checkout of {@code ref} for a run, used as the working directory of analysis agents (which never
     * write). Empty for in-memory workspaces.
     */
    default Optional<Path> checkout(UUID runId, String ref) {
        return Optional.empty();
    }

    /**
     * Merges {@code commits} onto {@code baseRef} in the given order, on the run branch {@code branch}, in a worktree
     * owned by {@code stageId}/{@code generation} (so that stage's compensation can remove it).
     */
    MergeOutcome merge(UUID runId, String stageId, int generation, String branch, String baseRef, List<String> commits,
                       String message);

    /** {@code ./mvnw -B verify} in the module directory at {@code ref}. */
    CommandResult verify(UUID runId, String ref);

    /** Pushes {@code ref} to {@code branch} and opens a draft PR, or returns the existing one. */
    PullRequestInfo pushAndOpenDraftPr(UUID runId, String branch, String ref, String title, String body);

    void markReadyForReview(UUID runId, PullRequestInfo pullRequest);

    /** Runs one compensation ({@link #COMPENSATIONS}) for a stage generation. Idempotent. */
    void compensate(UUID runId, String stageId, int generation, String action);
}
