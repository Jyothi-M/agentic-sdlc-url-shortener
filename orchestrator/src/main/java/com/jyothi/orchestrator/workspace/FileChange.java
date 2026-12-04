package com.jyothi.orchestrator.workspace;

import java.util.List;

/**
 * One file in a diff.
 *
 * @param oldPath       previous path for {@link ChangeType#RENAMED}, else null
 * @param symlinkTarget target if the new file is a symlink, else null
 */
public record FileChange(ChangeType type, String path, String oldPath, List<AddedLine> addedLines, int deletedLines,
                         String symlinkTarget) {

    public FileChange {
        addedLines = List.copyOf(addedLines);
    }

    public static FileChange added(String path, String content) {
        return new FileChange(ChangeType.ADDED, path, null, lines(content), 0, null);
    }

    public static FileChange modified(String path, List<AddedLine> added, int deleted) {
        return new FileChange(ChangeType.MODIFIED, path, null, added, deleted, null);
    }

    public static FileChange deleted(String path, int deleted) {
        return new FileChange(ChangeType.DELETED, path, null, List.of(), deleted, null);
    }

    public static FileChange renamed(String oldPath, String path) {
        return new FileChange(ChangeType.RENAMED, path, oldPath, List.of(), 0, null);
    }

    public static FileChange symlink(String path, String target) {
        return new FileChange(ChangeType.ADDED, path, null, List.of(), 0, target);
    }

    /** Every path this change touches: both sides of a rename. */
    public List<String> paths() {
        return oldPath == null ? List.of(path) : List.of(oldPath, path);
    }

    static List<AddedLine> lines(String content) {
        String[] split = content.split("\n", -1);
        int n = content.endsWith("\n") ? split.length - 1 : split.length;
        return java.util.stream.IntStream.range(0, n).mapToObj(i -> new AddedLine(i + 1, split[i])).toList();
    }
}
