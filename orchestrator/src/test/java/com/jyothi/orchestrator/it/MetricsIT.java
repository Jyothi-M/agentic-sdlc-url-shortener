package com.jyothi.orchestrator.it;

import static org.assertj.core.api.Assertions.assertThat;

import com.jyothi.orchestrator.metrics.MetricsSummaryService;
import com.jyothi.orchestrator.run.RunState;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** R13: the summary from known scenarios, with exact values (the clock only moves when the scenario says so). */
class MetricsIT extends EngineITBase {

    @Autowired
    MetricsSummaryService metrics;

    @Test
    @SuppressWarnings("unchecked")
    void summaryOfKnownScenarios() {
        clock.advance(Duration.ofDays(1000)); // leave runs of other tests outside the 1-day window

        // A: intake takes 10s; the final approval waits 60s for a human -> 70s with, 10s without human wait
        scripts.script("intake").takes(Duration.ofSeconds(10));
        UUID a = start("scenario A");
        settleTo(a, RunState.AWAITING_APPROVAL);
        clock.advance(Duration.ofSeconds(60));
        approve(a, "final-approval");
        settleTo(a, RunState.SUCCEEDED);
        scripts.reset();

        // B: intake fails once, retried after 2s backoff -> recovered in 2s; 2s end to end
        scripts.script("intake").failTimes(1);
        UUID b = start("scenario B");
        settleTo(b, RunState.AWAITING_APPROVAL);
        approve(b, "final-approval");
        settleTo(b, RunState.SUCCEEDED);
        scripts.reset();

        // C: implementation always fails: retry after 5s, fallback, then FAILED with one compensation; 5s end to end
        scripts.script("implementation").alwaysFail();
        UUID c = start("scenario C");
        settleTo(c, RunState.FAILED);

        Map<String, Object> m = metrics.summary("1d");
        assertThat(m).containsEntry("totalRuns", 3).containsEntry("terminalRuns", 3)
                .containsEntry("successRate", 0.6667)
                .containsEntry("retriesPerRun", 0.6667)
                .containsEntry("fallbacksPerRun", 0.3333)
                .containsEntry("replansPerRun", 0.0)
                .containsEntry("rollbackFrequency", 0.3333)
                .containsEntry("totalCompensations", 1)
                .containsEntry("unrecoveredFailures", 1);
        assertThat((Map<String, Object>) m.get("mttr")).containsEntry("meanMs", 2000L).containsEntry("mean", "PT2S")
                .containsEntry("recovered", 1).containsEntry("unrecovered", 1);
        Map<String, Map<String, Object>> e2e = (Map<String, Map<String, Object>>) m.get("endToEndLatency");
        assertThat(e2e.get("withHumanWait")).containsEntry("p50Ms", 5000L).containsEntry("p95Ms", 70000L).containsEntry("maxMs", 70000L);
        assertThat(e2e.get("withoutHumanWait")).containsEntry("p50Ms", 5000L).containsEntry("p95Ms", 10000L).containsEntry("maxMs", 10000L);
        Map<String, Map<String, Object>> stages = (Map<String, Map<String, Object>>) m.get("stageLatency");
        assertThat(stages.get("intake")).containsEntry("p50Ms", 0L).containsEntry("p95Ms", 10000L).containsEntry("count", 3);
        assertThat((Map<String, Long>) m.get("runsByOutcome")).containsExactlyInAnyOrderEntriesOf(Map.of("failed", 1L, "succeeded", 2L));
    }
}
