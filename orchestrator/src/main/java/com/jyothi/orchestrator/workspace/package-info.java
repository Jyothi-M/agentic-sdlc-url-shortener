/**
 * The target repository: isolated git worktrees per stage, branches from the baseline tag,
 * diffs, merges at joins, push and draft PRs, and the compensations used by rollback (reset worktree,
 * delete branch, close PR). Depends only on {@code common}.
 */
package com.jyothi.orchestrator.workspace;
