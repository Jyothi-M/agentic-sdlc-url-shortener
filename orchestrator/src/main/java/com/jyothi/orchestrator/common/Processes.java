package com.jyothi.orchestrator.common;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Runs external commands (git, gh, {@code ./mvnw}, {@code claude}) with a timeout. On timeout or when the calling
 * thread is interrupted the <em>whole process tree</em> is destroyed, so no orphaned build or agent keeps running.
 * stdout and stderr each go to a temp file, never through a pipe, so a chatty child can't block. They are kept apart
 * so callers that parse a command's output (JSON from {@code gh … --json}, git plumbing) read {@link Result#stdout()}
 * only: a tool printing a hint or warning on stderr must not corrupt the data.
 */
public final class Processes {

    /** How long a destroyed tree gets to exit before it is killed forcibly. */
    private static final Duration GRACE = Duration.ofSeconds(2);

    private Processes() {}

    /**
     * @param exitCode -1 when the process was killed on timeout
     * @param output   stdout followed by stderr, for diagnostics and error messages (not for parsing)
     * @param stdout   standard output only: what callers parse
     */
    public record Result(int exitCode, String output, String stdout, boolean timedOut, Duration duration) {

        public boolean ok() {
            return exitCode == 0 && !timedOut;
        }

        /** The last {@code n} lines of the output (for error messages). */
        public String tail(int n) {
            List<String> lines = output.lines().toList();
            return String.join("\n", lines.subList(Math.max(0, lines.size() - n), lines.size()));
        }
    }

    /** Thrown when the command could not be started at all (binary missing, cwd missing). */
    public static class StartException extends RuntimeException {
        public StartException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    public static Result run(List<String> command, Path cwd, Duration timeout) throws InterruptedException {
        return run(command, cwd, null, null, timeout);
    }

    /**
     * @param env   edits to the inherited environment (may be null)
     * @param stdin text written to the process's standard input, then closed (may be null)
     */
    public static Result run(List<String> command, Path cwd, Consumer<Map<String, String>> env, String stdin,
                             Duration timeout) throws InterruptedException {
        Path out;
        Path err;
        try {
            out = Files.createTempFile("sdlc-proc-", ".out");
            err = Files.createTempFile("sdlc-proc-", ".err");
        } catch (IOException e) {
            throw new StartException("cannot create a temp file for process output", e);
        }
        long started = System.nanoTime();
        Process process;
        try {
            ProcessBuilder builder = new ProcessBuilder(command).directory(cwd == null ? null : cwd.toFile())
                    .redirectOutput(out.toFile()).redirectError(err.toFile());
            if (stdin == null) {
                builder.redirectInput(ProcessBuilder.Redirect.from(nullDevice()));
            }
            if (env != null) {
                env.accept(builder.environment());
            }
            process = builder.start();
        } catch (IOException e) {
            delete(out);
            delete(err);
            throw new StartException("cannot start " + command.get(0) + ": " + e.getMessage(), e);
        }
        try {
            if (stdin != null) {
                try (OutputStream in = process.getOutputStream()) {
                    in.write(stdin.getBytes(StandardCharsets.UTF_8));
                } catch (IOException ignored) {
                    // the process exited without reading its input; its exit code tells the story
                }
            }
            boolean finished = process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS);
            if (!finished) {
                destroyTree(process);
            }
            Duration took = Duration.ofNanos(System.nanoTime() - started);
            String stdout = read(out);
            String stderr = read(err);
            String combined = stderr.isEmpty() ? stdout
                    : stdout.isEmpty() || stdout.endsWith("\n") ? stdout + stderr : stdout + "\n" + stderr;
            return new Result(finished ? process.exitValue() : -1, combined, stdout, !finished, took);
        } catch (InterruptedException e) {
            destroyTree(process);
            throw e;
        } finally {
            delete(out);
            delete(err);
        }
    }

    /** Destroys the process and all its descendants: gently first, then forcibly after a short grace period. */
    public static void destroyTree(Process process) {
        destroyTree(process.toHandle());
    }

    public static void destroyTree(ProcessHandle root) {
        List<ProcessHandle> tree = new java.util.ArrayList<>(root.descendants().toList()); // before the parent dies
        tree.add(root);
        tree.forEach(ProcessHandle::destroy);
        long deadline = System.nanoTime() + GRACE.toNanos();
        for (ProcessHandle p : tree) {
            long left = deadline - System.nanoTime();
            if (left <= 0) {
                break;
            }
            try {
                p.onExit().get(left, TimeUnit.NANOSECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception stillAlive) {
                // timed out: killed forcibly below
            }
        }
        tree.stream().filter(ProcessHandle::isAlive).forEach(ProcessHandle::destroyForcibly);
    }

    private static java.io.File nullDevice() {
        return new java.io.File(System.getProperty("os.name").startsWith("Windows") ? "NUL" : "/dev/null");
    }

    private static String read(Path file) {
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            try {
                return new String(Files.readAllBytes(file), StandardCharsets.ISO_8859_1);
            } catch (IOException again) {
                return "";
            }
        }
    }

    private static void delete(Path file) {
        try {
            Files.deleteIfExists(file);
        } catch (IOException ignored) {
            // temp file; the OS cleans it up eventually
        }
    }
}
