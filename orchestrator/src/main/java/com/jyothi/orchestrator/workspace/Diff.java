package com.jyothi.orchestrator.workspace;

import java.util.List;

/** Changes between two commits (or a worktree and its base). What every policy is evaluated on. */
public record Diff(String fromRef, String toRef, List<FileChange> changes) {

    public Diff {
        changes = List.copyOf(changes);
    }

    public int addedLines() {
        return changes.stream().mapToInt(c -> c.addedLines().size()).sum();
    }

    public int deletedLines() {
        return changes.stream().mapToInt(FileChange::deletedLines).sum();
    }

    public boolean isEmpty() {
        return changes.isEmpty();
    }
}
