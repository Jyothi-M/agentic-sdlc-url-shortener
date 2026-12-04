package com.jyothi.orchestrator.workspace.git;

import com.fasterxml.jackson.databind.JsonNode;
import com.jyothi.orchestrator.common.AppProperties;
import com.jyothi.orchestrator.common.Json;
import com.jyothi.orchestrator.common.Processes;
import com.jyothi.orchestrator.workspace.AddedLine;
import com.jyothi.orchestrator.workspace.ChangeType;
import com.jyothi.orchestrator.workspace.CommandResult;
import com.jyothi.orchestrator.workspace.Diff;
import com.jyothi.orchestrator.workspace.FileChange;
import com.jyothi.orchestrator.workspace.MergeOutcome;
import com.jyothi.orchestrator.workspace.PullRequestInfo;
import com.jyothi.orchestrator.workspace.Workspace;
import com.jyothi.orchestrator.workspace.WorkspaceHandle;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.locks.ReentrantLock;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The real workspace (docs/ARCHITECTURE.md §13): git worktrees of the target repository, outside it, under
 * {@code app.target.worktree-root/<runId>/}:
 * <ul>
 *   <li>{@code <stage>-g<gen>-a<attempt>}: a fresh detached worktree per writing attempt, at the stage's base commit.
 *       The orchestrator commits it and pins the commit as {@code refs/sdlc/<runId>/<stage>-g<gen>-a<attempt>}.</li>
 *   <li>{@code merge-<stage>-g<gen>}: the join's worktree, on the run branch (created from the base with
 *       {@code -B}); stage commits are merged in a fixed order, a conflict fails the merge.</li>
 *   <li>{@code read-<sha>}: read-only checkouts for analysis agents; {@code verify-<sha>}: a temporary checkout when
 *       no merge worktree is at the commit to verify.</li>
 * </ul>
 * Every diff comes from git ({@code from..to}), so all policies see the real change set. Only the orchestrator
 * pushes (with {@code gh} for the draft PR); merging is never automated. Compensations are idempotent.
 */
public class GitWorkspace implements Workspace {

    private static final Logger log = LoggerFactory.getLogger(GitWorkspace.class);
    private static final Pattern HUNK = Pattern.compile("^@@ -\\d+(?:,\\d+)? \\+(\\d+)(?:,\\d+)? @@");
    private static final int MAX_FAILURE_LINES = 40;
    private static final int MAX_LINE = 300;

    private final Path repo;
    private final Path root;
    private final String moduleDir;
    private final String branchPrefix;
    private final AppProperties.Git git;
    private final AppProperties.GitHub github;
    /** Serializes operations on the shared repository metadata (worktree add/remove, refs, branches, push). */
    private final ReentrantLock admin = new ReentrantLock();

    public GitWorkspace(AppProperties.Target target, AppProperties.Git git, AppProperties.GitHub github) {
        this.repo = Path.of(target.repoPath()).toAbsolutePath().normalize();
        this.root = Path.of(target.worktreeRoot()).toAbsolutePath().normalize();
        this.moduleDir = target.moduleDir();
        this.branchPrefix = target.branchPrefix();
        this.git = git;
        this.github = github;
        if (root.startsWith(repo)) {
            throw new IllegalStateException("app.target.worktree-root (" + root + ") must be outside the target repository ("
                    + repo + ")");
        }
        if (branchPrefix == null || branchPrefix.isBlank()) {
            throw new IllegalStateException("app.target.branch-prefix must not be blank");
        }
    }

    public Path repository() {
        return repo;
    }

    // ------------------------------------------------------------------------------------------------ worktrees

    @Override
    public WorkspaceHandle open(UUID runId, String stageId, int generation, int attempt, String baseRef) {
        String base = revParse(baseRef);
        Path dir = runDir(runId).resolve(attemptName(stageId, generation, attempt));
        withAdmin(() -> {
            removeWorktree(dir); // a resumed attempt always starts clean
            mkdirs(dir.getParent());
            git(repo, "worktree", "add", "--detach", dir.toString(), base);
        });
        return new WorkspaceHandle(dir.toString(), runId, stageId, generation, attempt, base);
    }

    @Override
    public Optional<Path> directory(WorkspaceHandle handle) {
        return Optional.of(Path.of(handle.id()));
    }

    @Override
    public Optional<Path> checkout(UUID runId, String ref) {
        String sha = revParse(ref);
        Path dir = runDir(runId).resolve("read-" + sha.substring(0, 12));
        withAdmin(() -> {
            if (!isWorktreeAt(dir, sha)) {
                removeWorktree(dir);
                mkdirs(dir.getParent());
                git(repo, "worktree", "add", "--detach", dir.toString(), sha);
            }
        });
        return Optional.of(dir);
    }

    @Override
    public void writeFile(WorkspaceHandle handle, String path, String content) {
        Path file = inside(handle, path);
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, content, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public void deleteFile(WorkspaceHandle handle, String path) {
        try {
            Files.deleteIfExists(inside(handle, path));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public Optional<String> readFile(WorkspaceHandle handle, String path) {
        Path file = inside(handle, path);
        try {
            return Files.isRegularFile(file) ? Optional.of(Files.readString(file, StandardCharsets.UTF_8)) : Optional.empty();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public boolean isClean(WorkspaceHandle handle) {
        Path dir = Path.of(handle.id());
        return git(dir, "status", "--porcelain", "--untracked-files=all").isBlank()
                && revParse(dir, "HEAD").equals(handle.baseRef());
    }

    @Override
    public Diff diff(WorkspaceHandle handle) {
        Path dir = Path.of(handle.id());
        git(dir, "add", "-A");
        return diff(dir, handle.baseRef(), "worktree", List.of("--cached", handle.baseRef()));
    }

    @Override
    public String commit(WorkspaceHandle handle, String message) {
        Path dir = Path.of(handle.id());
        git(dir, "add", "-A");
        git(dir, "commit", "--no-verify", "--allow-empty", "-q", "-m", message);
        String sha = revParse(dir, "HEAD");
        withAdmin(() -> git(repo, "update-ref", attemptRef(handle.runId(), handle.stageId(), handle.generation(),
                handle.attempt()), sha));
        return sha;
    }

    @Override
    public Diff diff(String fromRef, String toRef) {
        return diff(repo, fromRef, toRef, List.of(fromRef, toRef));
    }

    @Override
    public Optional<String> readFile(String ref, String path) {
        Processes.Result r = run(repo, gitCommand("show", ref + ":" + path), git.gitTimeout());
        return r.ok() ? Optional.of(r.stdout()) : Optional.empty();
    }

    @Override
    public List<String> listFiles(String ref, String directory) {
        String dir = directory.endsWith("/") ? directory : directory + "/";
        String out = git(repo, "ls-tree", "-r", "--name-only", "-z", ref, "--", dir);
        return Stream.of(out.split("\0")).filter(s -> !s.isEmpty()).sorted().toList();
    }

    // ------------------------------------------------------------------------------------------------ builds

    @Override
    public CommandResult compile(WorkspaceHandle handle) {
        return maven(Path.of(handle.id()), git.compileArgs(), git.compileTimeout(), "compile");
    }

    @Override
    public CommandResult verify(UUID runId, String ref) {
        String sha = revParse(ref);
        Path dir = mergeWorktreeAt(runId, sha).orElse(null);
        boolean temporary = dir == null;
        if (temporary) {
            Path tmp = runDir(runId).resolve("verify-" + sha.substring(0, 12));
            withAdmin(() -> {
                removeWorktree(tmp);
                mkdirs(tmp.getParent());
                git(repo, "worktree", "add", "--detach", tmp.toString(), sha);
            });
            dir = tmp;
        }
        try {
            return maven(dir, git.verifyArgs(), git.verifyTimeout(), "verify");
        } finally {
            if (temporary) {
                Path tmp = dir;
                withAdmin(() -> removeWorktree(tmp));
            }
        }
    }

    private CommandResult maven(Path worktree, List<String> args, Duration timeout, String what) {
        Path module = worktree.resolve(moduleDir);
        if (!Files.isRegularFile(module.resolve("mvnw"))) {
            return new CommandResult(false, what + ": no " + moduleDir + "/mvnw in the worktree", List.of());
        }
        List<String> command = new ArrayList<>(List.of("./mvnw"));
        command.addAll(args);
        Processes.Result r;
        try {
            r = Processes.run(command, module, env -> env.put("GIT_TERMINAL_PROMPT", "0"), null, timeout);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt(); // the attempt runner sees the flag and reports the cancellation
            return new CommandResult(false, what + " cancelled", List.of());
        } catch (Processes.StartException e) {
            return new CommandResult(false, what + ": " + e.getMessage(), List.of());
        }
        if (r.timedOut()) {
            return new CommandResult(false, what + " timed out after " + timeout + " (process tree killed)",
                    failureLines(r.output()));
        }
        String summary = summary(r.output(), what, r.exitCode());
        return r.exitCode() == 0 ? CommandResult.ok(summary) : new CommandResult(false, summary, failureLines(r.output()));
    }

    /** {@code BUILD SUCCESS/FAILURE} plus the last {@code Tests run:} line. */
    static String summary(String output, String what, int exitCode) {
        String tests = null;
        String build = null;
        for (String line : output.lines().toList()) {
            String l = stripLevel(line);
            if (l.startsWith("Tests run:") && !l.contains(" - in ")) {
                tests = l;
            }
            if (l.startsWith("BUILD SUCCESS") || l.startsWith("BUILD FAILURE")) {
                build = l;
            }
        }
        String head = build != null ? build : what + (exitCode == 0 ? " succeeded" : " failed (exit " + exitCode + ")");
        return tests == null ? head : head + "; " + tests;
    }

    /** Lines a human (or the next implementation attempt) needs: {@code [ERROR]} lines, else the tail. Bounded. */
    static List<String> failureLines(String output) {
        Set<String> errors = new LinkedHashSet<>();
        for (String line : output.lines().toList()) {
            if (line.contains("[ERROR]") && !stripLevel(line).isBlank()) {
                errors.add(cut(stripLevel(line)));
            }
            if (errors.size() >= MAX_FAILURE_LINES) {
                break;
            }
        }
        if (!errors.isEmpty()) {
            return List.copyOf(errors);
        }
        List<String> lines = output.lines().filter(l -> !l.isBlank()).toList();
        return lines.subList(Math.max(0, lines.size() - 20), lines.size()).stream().map(GitWorkspace::cut).toList();
    }

    private static String stripLevel(String line) {
        return line.replaceFirst("^\\[(INFO|ERROR|WARNING|WARN)]\\s*", "").strip();
    }

    private static String cut(String line) {
        return line.length() > MAX_LINE ? line.substring(0, MAX_LINE) + "…" : line;
    }

    // ------------------------------------------------------------------------------------------------ join

    @Override
    public MergeOutcome merge(UUID runId, String stageId, int generation, String branch, String baseRef,
                              List<String> commits, String message) {
        requireRunBranch(branch);
        String base = revParse(baseRef);
        Path dir = runDir(runId).resolve(mergeName(stageId, generation));
        withAdmin(() -> {
            removeWorktree(dir);
            releaseBranch(branch); // an older generation's merge worktree may still hold it
            mkdirs(dir.getParent());
            git(repo, "worktree", "add", "-B", branch, dir.toString(), base);
        });
        int n = 0;
        for (String commit : commits) {
            n++;
            Processes.Result r = run(dir, gitCommand("merge", "--no-ff", "--no-edit", "-m",
                    message + " (" + n + "/" + commits.size() + ": " + shortSha(commit) + ")", commit), git.gitTimeout());
            if (!r.ok()) {
                List<String> conflicts = Stream.of(git(dir, "diff", "--name-only", "-z", "--diff-filter=U").split("\0"))
                        .filter(s -> !s.isEmpty()).map(p -> p + " (merging " + shortSha(commit) + ")").toList();
                run(dir, gitCommand("merge", "--abort"), git.gitTimeout());
                if (conflicts.isEmpty()) {
                    conflicts = List.of("merge of " + shortSha(commit) + " failed: " + cut(r.tail(3).replace('\n', ' ')));
                }
                return new MergeOutcome(false, null, conflicts);
            }
        }
        return new MergeOutcome(true, revParse(dir, "HEAD"), List.of());
    }

    // ------------------------------------------------------------------------------------------------ GitHub

    @Override
    public PullRequestInfo pushAndOpenDraftPr(UUID runId, String branch, String ref, String title, String body) {
        requireRunBranch(branch);
        String sha = revParse(ref);
        // the run branch is ours alone, and is rewritten by re-plans, so a forced push is correct here
        withAdmin(() -> git(repo, "push", "--force", "--quiet", git.remote(), sha + ":refs/heads/" + branch));
        Optional<PullRequestInfo> existing = findOpenPr(branch);
        if (existing.isPresent()) {
            return existing.get();
        }
        gh(List.of("pr", "create", "--draft", "--base", github.baseBranch(), "--head", branch, "--title", title,
                "--body-file", "-"), body);
        return findOpenPr(branch).orElseThrow(() -> new IllegalStateException("gh pr create succeeded but no open PR "
                + "was found for " + branch));
    }

    @Override
    public void markReadyForReview(UUID runId, PullRequestInfo pullRequest) {
        JsonNode pr = Json.parse(gh(List.of("pr", "view", String.valueOf(pullRequest.number()), "--json",
                "number,url,isDraft,state"), null));
        if (pr.path("isDraft").asBoolean(false)) {
            gh(List.of("pr", "ready", String.valueOf(pullRequest.number())), null);
        }
    }

    private Optional<PullRequestInfo> findOpenPr(String branch) {
        JsonNode list = Json.parse(gh(List.of("pr", "list", "--head", branch, "--state", "open", "--json",
                "number,url,isDraft,headRefName", "--limit", "5"), null));
        for (JsonNode pr : list) {
            if (branch.equals(pr.path("headRefName").asText(branch))) {
                return Optional.of(new PullRequestInfo(pr.path("number").asInt(), pr.path("url").asText(), branch,
                        pr.path("isDraft").asBoolean(true)));
            }
        }
        return Optional.empty();
    }

    // ------------------------------------------------------------------------------------------------ compensations

    @Override
    public void compensate(UUID runId, String stageId, int generation, String action) {
        switch (action) {
            case RESET_WORKTREE, DROP_WORKTREE -> dropStageWorktrees(runId, stageId, generation);
            case CLOSE_PR_AND_DELETE_BRANCH -> closePrAndDeleteBranches(runId);
            default -> throw new IllegalArgumentException("unknown compensation " + action);
        }
    }

    /** Removes the generation's attempt worktrees, its merge worktree and run branch, and its pinned refs. */
    private void dropStageWorktrees(UUID runId, String stageId, int generation) {
        withAdmin(() -> {
            Path dir = runDir(runId);
            String attemptPrefix = stageId + "-g" + generation + "-a";
            for (Path wt : children(dir)) {
                String name = wt.getFileName().toString();
                if (name.startsWith(attemptPrefix)) {
                    removeWorktree(wt);
                } else if (name.equals(mergeName(stageId, generation))) {
                    Optional<String> branch = currentBranch(wt);
                    removeWorktree(wt);
                    branch.filter(b -> b.startsWith(branchPrefix)).ifPresent(this::deleteLocalBranch);
                }
            }
            for (String ref : refs("refs/sdlc/" + runId + "/" + attemptPrefix)) {
                git(repo, "update-ref", "-d", ref);
            }
            git(repo, "worktree", "prune");
        });
    }

    /** Closes the run's open PRs, deletes its remote and local branches. Branches are found by name, so it's idempotent. */
    private void closePrAndDeleteBranches(UUID runId) {
        String prefix = runBranchPrefix(runId);
        Set<String> remote = new LinkedHashSet<>();
        for (String line : git(repo, "ls-remote", "--heads", git.remote()).lines().toList()) {
            String[] parts = line.split("\t");
            if (parts.length == 2 && parts[1].startsWith("refs/heads/" + prefix)) {
                remote.add(parts[1].substring("refs/heads/".length()));
            }
        }
        for (String branch : remote) {
            Optional<PullRequestInfo> pr = findOpenPr(branch);
            if (pr.isPresent()) {
                gh(List.of("pr", "close", String.valueOf(pr.get().number()), "--comment",
                        "Closed by the SDLC orchestrator: run " + runId + " was rolled back."), null);
            }
            withAdmin(() -> git(repo, "push", "--quiet", git.remote(), "--delete", branch));
        }
        withAdmin(() -> {
            for (String ref : refs("refs/heads/" + prefix)) {
                String branch = ref.substring("refs/heads/".length());
                releaseBranch(branch);
                deleteLocalBranch(branch);
            }
            git(repo, "worktree", "prune");
        });
    }

    // ------------------------------------------------------------------------------------------------ diffs

    /**
     * Parses {@code git diff} of {@code range}: {@code --raw} for change types, paths and modes (symlinks), and a
     * zero-context patch for added lines (with their new line numbers) and deleted-line counts.
     */
    private Diff diff(Path cwd, String fromLabel, String toLabel, List<String> range) {
        List<String> rawArgs = new ArrayList<>(List.of("diff", "--raw", "-M", "-z", "--no-abbrev"));
        rawArgs.addAll(range);
        String raw = git(cwd, rawArgs.toArray(String[]::new));
        List<String> patchArgs = new ArrayList<>(List.of("diff", "-M", "-U0", "--no-color", "--no-ext-diff"));
        patchArgs.addAll(range);
        Map<String, PatchStats> patch = parsePatch(git(cwd, patchArgs.toArray(String[]::new)));

        List<FileChange> changes = new ArrayList<>();
        String[] tokens = raw.split("\0");
        for (int i = 0; i < tokens.length; i++) {
            String header = tokens[i];
            if (!header.startsWith(":")) {
                continue;
            }
            String[] meta = header.substring(1).split(" ");
            String newMode = meta[1];
            String newSha = meta[3];
            char status = meta[4].charAt(0);
            String path = tokens[++i];
            String oldPath = null;
            if (status == 'R' || status == 'C') {
                oldPath = path;
                path = tokens[++i];
            }
            PatchStats stats = patch.getOrDefault(path, PatchStats.EMPTY);
            String symlink = newMode.equals("120000") && status != 'D' ? blob(cwd, newSha) : null;
            ChangeType type = switch (status) {
                case 'A', 'C' -> ChangeType.ADDED;
                case 'D' -> ChangeType.DELETED;
                case 'R' -> ChangeType.RENAMED;
                default -> ChangeType.MODIFIED;
            };
            changes.add(new FileChange(type, path, type == ChangeType.RENAMED ? oldPath : null,
                    symlink == null ? stats.added() : List.of(), stats.deleted(), symlink));
        }
        changes.sort(Comparator.comparing(FileChange::path));
        return new Diff(fromLabel, toLabel, changes);
    }

    private record PatchStats(List<AddedLine> added, int deleted) {
        static final PatchStats EMPTY = new PatchStats(List.of(), 0);
    }

    static Map<String, PatchStats> parsePatch(String patch) {
        Map<String, PatchStats> out = new LinkedHashMap<>();
        String oldPath = null;
        String path = null;
        List<AddedLine> added = null;
        int deleted = 0;
        int next = 0;
        boolean inHunk = false;
        for (String line : patch.split("\n", -1)) {
            if (line.startsWith("diff --git ")) {
                if (path != null) {
                    out.put(path, new PatchStats(added, deleted));
                }
                oldPath = null;
                path = null;
                added = new ArrayList<>();
                deleted = 0;
                inHunk = false;
                continue;
            }
            if (added == null) {
                continue;
            }
            if (!inHunk) {
                if (line.startsWith("--- ")) {
                    oldPath = patchPath(line.substring(4), "a/");
                } else if (line.startsWith("+++ ")) {
                    String p = patchPath(line.substring(4), "b/");
                    path = p != null ? p : oldPath;
                } else if (line.startsWith("rename to ")) {
                    path = line.substring("rename to ".length());
                } else if (line.startsWith("@@")) {
                    inHunk = true;
                }
                if (!line.startsWith("@@")) {
                    continue;
                }
            }
            if (line.startsWith("@@")) {
                Matcher m = HUNK.matcher(line);
                next = m.find() ? Integer.parseInt(m.group(1)) : next;
                if (path == null) {
                    path = oldPath;
                }
            } else if (line.startsWith("+")) {
                added.add(new AddedLine(next++, line.substring(1)));
            } else if (line.startsWith("-")) {
                deleted++;
            }
        }
        if (path != null) {
            out.put(path, new PatchStats(added, deleted));
        }
        return out;
    }

    private static String patchPath(String spec, String prefix) {
        String s = spec.endsWith("\t") ? spec.substring(0, spec.length() - 1) : spec;
        if (s.equals("/dev/null")) {
            return null;
        }
        if (s.startsWith("\"") && s.endsWith("\"")) {
            s = s.substring(1, s.length() - 1);
        }
        return s.startsWith(prefix) ? s.substring(prefix.length()) : s;
    }

    private String blob(Path cwd, String sha) {
        return git(cwd, "cat-file", "-p", sha).strip();
    }

    // ------------------------------------------------------------------------------------------------ helpers

    private Path runDir(UUID runId) {
        return root.resolve(runId.toString());
    }

    private String runBranchPrefix(UUID runId) {
        return branchPrefix + runId.toString().substring(0, 8);
    }

    private static String attemptName(String stageId, int generation, int attempt) {
        return stageId + "-g" + generation + "-a" + attempt;
    }

    private static String mergeName(String stageId, int generation) {
        return "merge-" + stageId + "-g" + generation;
    }

    private static String attemptRef(UUID runId, String stageId, int generation, int attempt) {
        return "refs/sdlc/" + runId + "/" + attemptName(stageId, generation, attempt);
    }

    private void requireRunBranch(String branch) {
        if (branch == null || !branch.startsWith(branchPrefix) || branch.equals(github.baseBranch())
                || branch.length() <= branchPrefix.length()) {
            throw new IllegalArgumentException("refusing to write branch '" + branch + "': run branches must start with '"
                    + branchPrefix + "'");
        }
    }

    private Path inside(WorkspaceHandle handle, String path) {
        Path dir = Path.of(handle.id());
        Path file = dir.resolve(path).normalize();
        if (!file.startsWith(dir) || file.startsWith(dir.resolve(".git"))) {
            throw new IllegalArgumentException("path escapes the worktree: " + path);
        }
        return file;
    }

    private String revParse(String ref) {
        return revParse(repo, ref);
    }

    private String revParse(Path cwd, String ref) {
        return git(cwd, "rev-parse", "--verify", "--quiet", ref + "^{commit}").strip();
    }

    private boolean isWorktreeAt(Path dir, String sha) {
        if (!Files.isDirectory(dir)) {
            return false;
        }
        Processes.Result r = run(dir, gitCommand("rev-parse", "HEAD"), git.gitTimeout());
        return r.ok() && r.stdout().strip().equals(sha);
    }

    private Optional<Path> mergeWorktreeAt(UUID runId, String sha) {
        return children(runDir(runId)).stream()
                .filter(p -> p.getFileName().toString().startsWith("merge-"))
                .filter(p -> isWorktreeAt(p, sha))
                .findFirst();
    }

    private Optional<String> currentBranch(Path worktree) {
        if (!Files.isDirectory(worktree)) {
            return Optional.empty();
        }
        Processes.Result r = run(worktree, gitCommand("symbolic-ref", "--quiet", "--short", "HEAD"), git.gitTimeout());
        return r.ok() ? Optional.of(r.stdout().strip()) : Optional.empty();
    }

    /** Removes any worktree that has {@code branch} checked out, so the branch can be reset or deleted. */
    private void releaseBranch(String branch) {
        String current = null;
        for (String line : git(repo, "worktree", "list", "--porcelain").lines().toList()) {
            if (line.startsWith("worktree ")) {
                current = line.substring("worktree ".length());
            } else if (line.equals("branch refs/heads/" + branch) && current != null) {
                Path wt = Path.of(current).toAbsolutePath().normalize();
                if (wt.equals(repo)) {
                    throw new IllegalStateException("run branch " + branch + " is checked out in the main repository");
                }
                removeWorktree(wt);
            }
        }
    }

    private void deleteLocalBranch(String branch) {
        if (refs("refs/heads/" + branch).contains("refs/heads/" + branch)) {
            git(repo, "branch", "-D", branch);
        }
    }

    /** Refs whose full name starts with {@code prefix} (lists the enclosing directory, then filters). */
    private List<String> refs(String prefix) {
        String parent = prefix.substring(0, prefix.lastIndexOf('/') + 1);
        return git(repo, "for-each-ref", "--format=%(refname)", parent).lines()
                .filter(l -> l.startsWith(prefix)).toList();
    }

    private void removeWorktree(Path dir) {
        if (!Files.exists(dir)) {
            return;
        }
        Processes.Result r = run(repo, gitCommand("worktree", "remove", "--force", "--force", dir.toString()),
                git.gitTimeout());
        if (!r.ok() && Files.exists(dir)) {
            deleteRecursively(dir);
        }
        run(repo, gitCommand("worktree", "prune"), git.gitTimeout());
    }

    private static List<Path> children(Path dir) {
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        try (Stream<Path> s = Files.list(dir)) {
            return s.sorted().toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void mkdirs(Path dir) {
        try {
            Files.createDirectories(dir);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void deleteRecursively(Path dir) {
        try (Stream<Path> s = Files.walk(dir)) {
            s.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException e) {
                    log.warn("cannot delete {}", p, e);
                }
            });
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String shortSha(String sha) {
        return sha.length() > 10 ? sha.substring(0, 10) : sha;
    }

    private void withAdmin(Runnable action) {
        admin.lock();
        try {
            action.run();
        } finally {
            admin.unlock();
        }
    }

    private List<String> gitCommand(String... args) {
        List<String> cmd = new ArrayList<>(List.of(git.binary(),
                "-c", "user.name=" + git.authorName(), "-c", "user.email=" + git.authorEmail(),
                "-c", "core.quotepath=false", "-c", "commit.gpgsign=false", "-c", "core.hooksPath=/dev/null"));
        cmd.addAll(List.of(args));
        return cmd;
    }

    /** Runs git and returns its stdout (callers parse it); throws with the stdout+stderr tail on failure. */
    String git(Path cwd, String... args) {
        Processes.Result r = run(cwd, gitCommand(args), git.gitTimeout());
        if (!r.ok()) {
            throw new GitException("git " + String.join(" ", args) + " failed (exit " + r.exitCode()
                    + (r.timedOut() ? ", timed out" : "") + "): " + r.tail(5));
        }
        return r.stdout();
    }

    private String gh(List<String> args, String stdin) {
        List<String> cmd = new ArrayList<>();
        cmd.add(github.binary());
        cmd.addAll(args);
        Processes.Result r;
        try {
            r = Processes.run(cmd, repo, env -> env.put("GH_PROMPT_DISABLED", "1"), stdin, github.timeout());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new GitException("gh " + args.get(0) + " " + args.get(1) + " interrupted");
        }
        if (!r.ok()) {
            throw new GitException("gh " + String.join(" ", args.subList(0, Math.min(2, args.size()))) + " failed (exit "
                    + r.exitCode() + (r.timedOut() ? ", timed out" : "") + "): " + r.tail(5));
        }
        return r.stdout(); // gh prints hints and notices on stderr; only stdout is data
    }

    private Processes.Result run(Path cwd, List<String> command, Duration timeout) {
        try {
            return Processes.run(command, cwd, env -> {
                env.put("GIT_TERMINAL_PROMPT", "0");
                env.put("LC_ALL", "C");
            }, null, timeout);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new GitException(command.get(command.size() - 1) + ": interrupted");
        }
    }

    /** A git or gh command failed. Messages hold command output tails, never credentials. */
    public static class GitException extends RuntimeException {
        public GitException(String message) {
            super(message);
        }
    }
}
