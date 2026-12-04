package com.jyothi.orchestrator.workspace.fake;

import com.jyothi.orchestrator.common.Json;
import com.jyothi.orchestrator.workspace.AddedLine;
import com.jyothi.orchestrator.workspace.CommandResult;
import com.jyothi.orchestrator.workspace.Diff;
import com.jyothi.orchestrator.workspace.FileChange;
import com.jyothi.orchestrator.workspace.MergeOutcome;
import com.jyothi.orchestrator.workspace.PullRequestInfo;
import com.jyothi.orchestrator.workspace.Workspace;
import com.jyothi.orchestrator.workspace.WorkspaceHandle;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * An in-memory repository: commits are full snapshots ({@code path → content}) with a parent. Deterministic
 * and scriptable, so every engine path that touches the repository can be tested without git:
 * <ul>
 *   <li>a file containing {@value #COMPILE_ERROR} fails {@link #compile}; {@link #failVerify} makes
 *       {@link #verify} fail the next N times;</li>
 *   <li>{@link #failCompensation} makes a compensation throw; every compensation and PR action is logged.</li>
 * </ul>
 */
public class FakeWorkspace implements Workspace {

    public static final String COMPILE_ERROR = "DOES_NOT_COMPILE";

    private record Commit(String id, String parent, Map<String, String> files) {}

    private final String baseRef;
    private final Map<String, Commit> commits = new ConcurrentHashMap<>();
    private final Map<String, Map<String, String>> worktrees = new ConcurrentHashMap<>();
    private final Map<String, WorkspaceHandle> handles = new ConcurrentHashMap<>();
    private final Map<UUID, PullRequestInfo> pullRequests = new ConcurrentHashMap<>();
    private final List<String> log = new CopyOnWriteArrayList<>();
    private final Map<String, AtomicInteger> compensationFailures = new ConcurrentHashMap<>();
    private final AtomicInteger verifyFailures = new AtomicInteger();
    private final AtomicInteger prNumbers = new AtomicInteger(100);

    public FakeWorkspace(String baseRef) {
        this.baseRef = baseRef;
        reset();
    }

    /** Back to the seeded baseline (a small {@code service/} tree) with no runs, PRs or scripted failures. */
    public synchronized void reset() {
        commits.clear();
        worktrees.clear();
        handles.clear();
        pullRequests.clear();
        log.clear();
        compensationFailures.clear();
        verifyFailures.set(0);
        Map<String, String> files = new TreeMap<>();
        files.put("README.md", "# url-shortener monorepo\n");
        files.put("service/pom.xml", pom(List.of("org.springframework.boot:spring-boot-starter-web",
                "org.postgresql:postgresql", "org.flywaydb:flyway-core")));
        files.put("service/README.md", "# URL shortener service\n");
        files.put("service/src/main/resources/db/migration/V1__create_links.sql", "create table link (id bigint);\n");
        files.put("service/src/main/resources/db/migration/V2__add_link_index.sql", "create index ix on link (id);\n");
        files.put("service/src/main/java/com/jyothi/shortener/ShortenerApplication.java", "class ShortenerApplication {}\n");
        commits.put(baseRef, new Commit(baseRef, null, files));
    }

    /** A minimal pom with the given {@code groupId:artifactId} dependencies. */
    public static String pom(List<String> coordinates) {
        StringBuilder deps = new StringBuilder();
        for (String c : coordinates) {
            String[] ga = c.split(":");
            deps.append("    <dependency><groupId>").append(ga[0]).append("</groupId><artifactId>").append(ga[1])
                    .append("</artifactId></dependency>\n");
        }
        return "<project>\n  <dependencies>\n" + deps + "  </dependencies>\n</project>\n";
    }

    public void failVerify(int times) {
        verifyFailures.set(times);
    }

    public void failCompensation(String action, int times) {
        compensationFailures.put(action, new AtomicInteger(times));
    }

    /** Everything outward that happened, in order: {@code compensate:<stage>:<gen>:<action>}, {@code pr:open:…}, … */
    public List<String> log() {
        return List.copyOf(log);
    }

    public Optional<PullRequestInfo> pullRequest(UUID runId) {
        return Optional.ofNullable(pullRequests.get(runId));
    }

    @Override
    public WorkspaceHandle open(UUID runId, String stageId, int generation, int attempt, String ref) {
        Commit base = commit(ref);
        String id = runId + "/" + stageId + "/g" + generation + "/a" + attempt;
        WorkspaceHandle handle = new WorkspaceHandle(id, runId, stageId, generation, attempt, base.id());
        worktrees.put(id, new TreeMap<>(base.files()));
        handles.put(id, handle);
        return handle;
    }

    @Override
    public void writeFile(WorkspaceHandle handle, String path, String content) {
        worktree(handle).put(path, content);
    }

    @Override
    public void deleteFile(WorkspaceHandle handle, String path) {
        worktree(handle).remove(path);
    }

    @Override
    public Optional<String> readFile(WorkspaceHandle handle, String path) {
        return Optional.ofNullable(worktree(handle).get(path));
    }

    @Override
    public boolean isClean(WorkspaceHandle handle) {
        return worktree(handle).equals(commit(handle.baseRef()).files());
    }

    @Override
    public Diff diff(WorkspaceHandle handle) {
        return diff(handle.baseRef(), commit(handle.baseRef()).files(), "worktree", worktree(handle));
    }

    @Override
    public synchronized String commit(WorkspaceHandle handle, String message) {
        Map<String, String> files = new TreeMap<>(worktree(handle));
        String id = "c" + Json.sha256(handle.baseRef() + "\n" + message + "\n" + files).substring(0, 12);
        commits.putIfAbsent(id, new Commit(id, handle.baseRef(), files));
        return id;
    }

    @Override
    public Diff diff(String fromRef, String toRef) {
        return diff(fromRef, commit(fromRef).files(), toRef, commit(toRef).files());
    }

    @Override
    public Optional<String> readFile(String ref, String path) {
        return Optional.ofNullable(commit(ref).files().get(path));
    }

    @Override
    public List<String> listFiles(String ref, String directory) {
        String prefix = directory.endsWith("/") ? directory : directory + "/";
        return commit(ref).files().keySet().stream().filter(p -> p.startsWith(prefix)).sorted().toList();
    }

    @Override
    public CommandResult compile(WorkspaceHandle handle) {
        List<String> broken = worktree(handle).entrySet().stream()
                .filter(e -> e.getValue().contains(COMPILE_ERROR)).map(e -> e.getKey() + ": does not compile").toList();
        return broken.isEmpty() ? CommandResult.ok("compiled") : new CommandResult(false, "compilation failed", broken);
    }

    @Override
    public synchronized MergeOutcome merge(UUID runId, String stageId, int generation, String branch, String base,
                                           List<String> toMerge, String message) {
        Map<String, String> baseFiles = commit(base).files();
        Map<String, String> result = new TreeMap<>(baseFiles);
        Map<String, String> changedBy = new HashMap<>();
        List<String> conflicts = new ArrayList<>();
        for (String id : toMerge) {
            Commit c = commit(id);
            Map<String, String> parent = commit(c.parent()).files();
            TreeSet<String> paths = new TreeSet<>(parent.keySet());
            paths.addAll(c.files().keySet());
            for (String path : paths) {
                String before = parent.get(path);
                String after = c.files().get(path);
                if (Objects.equals(before, after)) {
                    continue;
                }
                if (changedBy.containsKey(path) && !Objects.equals(result.get(path), after)) {
                    conflicts.add(path + " (" + changedBy.get(path) + " vs " + id + ")");
                    continue;
                }
                changedBy.put(path, id);
                if (after == null) {
                    result.remove(path);
                } else {
                    result.put(path, after);
                }
            }
        }
        log.add("merge:" + runId + ":" + String.join(",", toMerge) + (conflicts.isEmpty() ? "" : ":conflict"));
        if (!conflicts.isEmpty()) {
            return new MergeOutcome(false, null, conflicts);
        }
        String id = "m" + Json.sha256(base + "\n" + toMerge + "\n" + result).substring(0, 12);
        commits.putIfAbsent(id, new Commit(id, base, result));
        return new MergeOutcome(true, id, List.of());
    }

    @Override
    public CommandResult verify(UUID runId, String ref) {
        commit(ref);
        if (verifyFailures.getAndUpdate(n -> Math.max(0, n - 1)) > 0) {
            return new CommandResult(false, "Tests run: 12, Failures: 1",
                    List.of("LinkExpiryTest.expiredLinkReturns410: expected 410 but was 302"));
        }
        return CommandResult.ok("Tests run: 12, Failures: 0");
    }

    @Override
    public synchronized PullRequestInfo pushAndOpenDraftPr(UUID runId, String branch, String ref, String title, String body) {
        commit(ref);
        PullRequestInfo existing = pullRequests.get(runId);
        if (existing != null) {
            log.add("pr:exists:" + existing.number());
            return existing;
        }
        int number = prNumbers.incrementAndGet();
        PullRequestInfo pr = new PullRequestInfo(number, "https://github.example/pulls/" + number, branch, true);
        pullRequests.put(runId, pr);
        log.add("push:" + branch + ":" + ref);
        log.add("pr:open:" + number);
        return pr;
    }

    @Override
    public void markReadyForReview(UUID runId, PullRequestInfo pullRequest) {
        pullRequests.computeIfPresent(runId, (id, pr) -> new PullRequestInfo(pr.number(), pr.url(), pr.branch(), false));
        log.add("pr:ready:" + pullRequest.number());
    }

    @Override
    public void compensate(UUID runId, String stageId, int generation, String action) {
        if (!COMPENSATIONS.contains(action)) {
            throw new IllegalArgumentException("unknown compensation " + action);
        }
        AtomicInteger failures = compensationFailures.get(action);
        if (failures != null && failures.getAndDecrement() > 0) {
            log.add("compensate-failed:" + stageId + ":" + generation + ":" + action);
            throw new IllegalStateException("scripted failure of " + action);
        }
        if (CLOSE_PR_AND_DELETE_BRANCH.equals(action)) {
            PullRequestInfo pr = pullRequests.remove(runId);
            if (pr != null) {
                log.add("pr:closed:" + pr.number());
            }
        }
        log.add("compensate:" + stageId + ":" + generation + ":" + action);
    }

    private Commit commit(String ref) {
        Commit c = ref == null ? null : commits.get(ref);
        if (c == null) {
            throw new IllegalArgumentException("unknown ref " + ref);
        }
        return c;
    }

    private Map<String, String> worktree(WorkspaceHandle handle) {
        Map<String, String> files = worktrees.get(handle.id());
        if (files == null) {
            throw new IllegalArgumentException("unknown worktree " + handle.id());
        }
        return files;
    }

    private static Diff diff(String fromRef, Map<String, String> from, String toRef, Map<String, String> to) {
        TreeSet<String> paths = new TreeSet<>(from.keySet());
        paths.addAll(to.keySet());
        List<FileChange> changes = new ArrayList<>();
        for (String path : paths) {
            String before = from.get(path);
            String after = to.get(path);
            if (Objects.equals(before, after)) {
                continue;
            }
            if (before == null) {
                changes.add(FileChange.added(path, after));
            } else if (after == null) {
                changes.add(FileChange.deleted(path, lineCount(before)));
            } else {
                changes.add(lineDiff(path, before, after));
            }
        }
        return new Diff(fromRef, toRef, changes);
    }

    /** Multiset line diff: good enough for policies, which care about added lines and counts. */
    private static FileChange lineDiff(String path, String before, String after) {
        Map<String, Integer> old = new HashMap<>();
        for (String line : before.split("\n", -1)) {
            old.merge(line, 1, Integer::sum);
        }
        List<AddedLine> added = new ArrayList<>();
        String[] lines = after.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            if (old.getOrDefault(lines[i], 0) > 0) {
                old.merge(lines[i], -1, Integer::sum);
            } else if (!(i == lines.length - 1 && lines[i].isEmpty())) {
                added.add(new AddedLine(i + 1, lines[i]));
            }
        }
        int deleted = old.entrySet().stream().filter(e -> !e.getKey().isEmpty()).mapToInt(Map.Entry::getValue).sum();
        return FileChange.modified(path, added, deleted);
    }

    private static int lineCount(String content) {
        return (int) content.lines().count();
    }
}
