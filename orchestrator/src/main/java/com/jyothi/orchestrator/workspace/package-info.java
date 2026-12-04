/**
 * The target repository: isolated git worktrees per stage, branches from the baseline tag,
 * diffs, merges at joins, push and draft PRs, and the compensations used by rollback (reset worktree,
 * delete branch, close PR). {@code workspace.git} is the real implementation (git worktrees, gh for draft PRs);
 * {@code workspace.fake} the in-memory one tests use. Depends only on {@code common}.
 */
package com.jyothi.orchestrator.workspace;
