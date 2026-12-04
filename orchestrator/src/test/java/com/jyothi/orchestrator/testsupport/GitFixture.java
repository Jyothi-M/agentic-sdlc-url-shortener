package com.jyothi.orchestrator.testsupport;

import com.jyothi.orchestrator.common.AppProperties;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * A throwaway target repository for git tests, with no network and no real tools:
 * <ul>
 *   <li>{@code repo/}: a monorepo-shaped repository ({@code README.md}, {@code service/} with a pom, two applied
 *       migrations, a class) committed on {@code main} and tagged {@code v1.1-layer1};</li>
 *   <li>{@code remote.git}: a local bare repository as {@code origin} (pushes stay on disk);</li>
 *   <li>{@code service/mvnw}: a stub Maven wrapper that prints a Maven-like log; it fails when the worktree contains
 *       {@code service/FAIL_BUILD} and prints its contents as {@code [ERROR]} lines;</li>
 *   <li>{@code bin/gh}: a stub GitHub CLI that keeps one PR in {@code gh-state/} and logs every call to
 *       {@code gh.log}.</li>
 * </ul>
 */
public final class GitFixture {

    public static final String BASE_TAG = "v1.1-layer1";

    public final Path dir;
    public final Path repo;
    public final Path remote;
    public final Path worktrees;
    public final Path bin;
    public final Path gh;
    public final Path ghLog;

    private GitFixture(Path dir) {
        this.dir = dir;
        this.repo = dir.resolve("repo");
        this.remote = dir.resolve("remote.git");
        this.worktrees = dir.resolve("worktrees");
        this.bin = dir.resolve("bin");
        this.gh = bin.resolve("gh");
        this.ghLog = dir.resolve("gh.log");
    }

    public static GitFixture create(Path dir) {
        GitFixture f = new GitFixture(dir);
        f.init();
        return f;
    }

    private void init() {
        mkdirs(repo);
        mkdirs(bin);
        run(dir, "git", "init", "-q", "--bare", remote.toString());
        run(repo, "git", "init", "-q"); // no `-b`: works with git < 2.28
        run(repo, "git", "symbolic-ref", "HEAD", "refs/heads/main");
        write(repo.resolve(".gitignore"), "target/\n");
        write(repo.resolve("README.md"), "# url-shortener monorepo\n");
        write(repo.resolve("service/pom.xml"), """
                <project>
                  <dependencies>
                    <dependency><groupId>org.springframework.boot</groupId><artifactId>spring-boot-starter-web</artifactId></dependency>
                    <dependency><groupId>org.postgresql</groupId><artifactId>postgresql</artifactId></dependency>
                  </dependencies>
                </project>
                """);
        write(repo.resolve("service/README.md"), "# URL shortener service\n\nShortens links.\n");
        write(repo.resolve("service/src/main/resources/db/migration/V1__create_links.sql"), "create table link (id bigint);\n");
        write(repo.resolve("service/src/main/resources/db/migration/V2__add_link_index.sql"), "create index ix on link (id);\n");
        write(repo.resolve("service/src/main/java/com/jyothi/shortener/ShortenerApplication.java"),
                "package com.jyothi.shortener;\n\nclass ShortenerApplication {\n    void run() {}\n}\n");
        executable(repo.resolve("service/mvnw"), """
                #!/usr/bin/env bash
                # stub Maven wrapper for tests: no Java, no network
                echo "[INFO] Scanning for projects..."
                echo "[INFO] stub mvnw $*"
                if [ -f FAIL_BUILD ]; then
                  while IFS= read -r line; do echo "[ERROR] $line"; done < FAIL_BUILD
                  echo "[INFO] BUILD FAILURE"
                  exit 1
                fi
                echo "[INFO] Tests run: 3, Failures: 0, Errors: 0, Skipped: 0"
                echo "[INFO] BUILD SUCCESS"
                """);
        run(repo, "git", "add", "-A");
        commit(repo, "baseline");
        run(repo, "git", "tag", BASE_TAG);
        run(repo, "git", "remote", "add", "origin", remote.toString());
        run(repo, "git", "push", "-q", "origin", "main", BASE_TAG);
        executable(gh, ghStub());
    }

    /**
     * A stub {@code gh} with one PR of state on disk. Supports {@code pr list|create|view|ready|close}. Like real
     * {@code gh} 2.106+, it prints a hint on stderr for every call, so tests catch parsers that read stderr.
     */
    private String ghStub() {
        Path state = dir.resolve("gh-state");
        return """
                #!/usr/bin/env bash
                STATE='%s'
                LOG='%s'
                mkdir -p "$STATE"
                echo "$*" >> "$LOG"
                head=""; prev=""
                for a in "$@"; do [ "$prev" = "--head" ] && head="$a"; prev="$a"; done
                # like real gh >= 2.106: a hint on stderr for PR commands; callers must parse stdout only
                echo "hint: if you need to wait for this pull request to be reviewed, use gh event listen" >&2
                pr_json() { echo "{\\"number\\":7,\\"url\\":\\"https://github.example/o/r/pull/7\\",\\"isDraft\\":$(cat "$STATE/draft"),\\"headRefName\\":\\"$(cat "$STATE/head")\\",\\"state\\":\\"OPEN\\"}"; }
                case "$1 $2" in
                  "pr list")
                    if [ -f "$STATE/head" ] && [ "$(cat "$STATE/head")" = "$head" ]; then echo "[$(pr_json)]"; else echo "[]"; fi ;;
                  "pr create")
                    cat > "$STATE/body.md"
                    echo "$head" > "$STATE/head"; echo true > "$STATE/draft"
                    echo "https://github.example/o/r/pull/7" ;;
                  "pr view")
                    if [ -f "$STATE/head" ]; then pr_json; else echo "no pull requests found" >&2; exit 1; fi ;;
                  "pr ready")
                    echo false > "$STATE/draft" ;;
                  "pr close")
                    rm -f "$STATE/head" "$STATE/draft" ;;
                  *)
                    echo "stub gh: unsupported: $*" >&2; exit 2 ;;
                esac
                """.formatted(state, ghLog);
    }

    /** {@code AppProperties.Target} pointing at this fixture. */
    public AppProperties.Target target() {
        return new AppProperties.Target(repo.toString(), BASE_TAG, List.of("service/**"), "service", worktrees.toString(),
                "sdlc/");
    }

    public AppProperties.Git git() {
        return new AppProperties.Git("git", "origin", "sdlc-test", "sdlc-test@localhost", Duration.ofSeconds(30),
                Duration.ofSeconds(30), Duration.ofSeconds(30), List.of("-B", "-q", "compile"), List.of("-B", "verify"));
    }

    public AppProperties.GitHub github() {
        return new AppProperties.GitHub(gh.toString(), "main", Duration.ofSeconds(30), "http://localhost:8081/runs/{runId}");
    }

    public List<String> ghCalls() {
        try {
            return Files.exists(ghLog) ? Files.readAllLines(ghLog) : List.of();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public String prBody() {
        try {
            return Files.readString(dir.resolve("gh-state/body.md"));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Branch names on the bare remote. */
    public List<String> remoteBranches() {
        return run(remote, "git", "for-each-ref", "--format=%(refname:short)", "refs/heads/").lines().toList();
    }

    public String remoteSha(String branch) {
        return run(remote, "git", "rev-parse", "refs/heads/" + branch).strip();
    }

    public String sha(String ref) {
        return run(repo, "git", "rev-parse", ref + "^{commit}").strip();
    }

    public static void commit(Path cwd, String message) {
        run(cwd, "git", "-c", "user.name=fixture", "-c", "user.email=fixture@localhost", "-c", "commit.gpgsign=false",
                "commit", "-q", "-m", message);
    }

    public static void write(Path file, String content) {
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, content, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static void executable(Path file, String content) {
        write(file, content);
        try {
            Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rwxr-xr-x"));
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

    /** Runs a command and returns its output; fails the test on a non-zero exit. */
    public static String run(Path cwd, String... command) {
        try {
            Path out = Files.createTempFile("fixture-", ".log");
            try {
                Process p = new ProcessBuilder(new ArrayList<>(List.of(command))).directory(cwd.toFile())
                        .redirectErrorStream(true).redirectOutput(out.toFile()).start();
                if (!p.waitFor(60, TimeUnit.SECONDS)) {
                    p.destroyForcibly();
                    throw new IllegalStateException("timed out: " + String.join(" ", command));
                }
                String output = Files.readString(out);
                if (p.exitValue() != 0) {
                    throw new IllegalStateException(String.join(" ", command) + " failed: " + output);
                }
                return output;
            } finally {
                Files.deleteIfExists(out);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
