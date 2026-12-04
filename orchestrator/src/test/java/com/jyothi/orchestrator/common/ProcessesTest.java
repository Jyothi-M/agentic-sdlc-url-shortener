package com.jyothi.orchestrator.common;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Regression: {@code gh} 2.106 prints a hint on stderr after {@code gh pr view --json …}. Merged output made
 * {@code GitWorkspace.markReadyForReview} fail with "invalid JSON: Unrecognized token 'hint'", so final approval
 * never marked the draft PR ready. Callers parse {@link Processes.Result#stdout()}; {@code output()} is diagnostics.
 */
class ProcessesTest {

    private static Processes.Result sh(String script) throws InterruptedException {
        return Processes.run(List.of("bash", "-c", script), null, Duration.ofSeconds(10));
    }

    @Test
    void stdoutIsKeptApartFromStderrSoItCanBeParsed() throws Exception {
        Processes.Result r = sh("echo '{\"isDraft\":true}'; echo 'hint: use gh event listen' >&2");

        assertThat(r.ok()).isTrue();
        assertThat(r.stdout()).isEqualTo("{\"isDraft\":true}\n");
        assertThat(Json.parse(r.stdout()).path("isDraft").asBoolean()).isTrue();
        assertThat(r.output()).isEqualTo("{\"isDraft\":true}\nhint: use gh event listen\n");
    }

    @Test
    void failuresStillReportStderrInTheTail() throws Exception {
        Processes.Result r = sh("printf 'partial'; echo 'fatal: bad ref' >&2; exit 3");

        assertThat(r.ok()).isFalse();
        assertThat(r.exitCode()).isEqualTo(3);
        assertThat(r.stdout()).isEqualTo("partial");
        assertThat(r.output()).isEqualTo("partial\nfatal: bad ref\n");
        assertThat(r.tail(1)).isEqualTo("fatal: bad ref");
    }

    @Test
    void quietStderrLeavesOutputEqualToStdout() throws Exception {
        Processes.Result r = sh("echo one; echo two");
        assertThat(r.output()).isEqualTo(r.stdout()).isEqualTo("one\ntwo\n");
    }
}
