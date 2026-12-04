package com.jyothi.orchestrator.metrics;

import static org.assertj.core.api.Assertions.assertThat;

import com.jyothi.orchestrator.metrics.MetricsCalculator.AttemptPoint;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class MetricsCalculatorTest {

    static final Instant T = Instant.parse("2026-01-01T00:00:00Z");

    @Test
    void nearestRankPercentiles() {
        assertThat(MetricsCalculator.percentile(List.of(30L, 10L, 20L), 0.5)).isEqualTo(20);
        assertThat(MetricsCalculator.percentile(List.of(30L, 10L, 20L), 0.95)).isEqualTo(30);
        assertThat(MetricsCalculator.percentile(List.of(7L), 0.5)).isEqualTo(7);
        assertThat(MetricsCalculator.percentile(List.of(1L, 2L, 3L, 4L), 0.5)).isEqualTo(2);
    }

    @Test
    void mttrMeasuresFromTheFirstFailureOfAnEpisodeToTheNextSuccess() {
        List<AttemptPoint> attempts = List.of(
                new AttemptPoint("r1", "intake", 1, true, false, T),
                new AttemptPoint("r1", "intake", 2, true, false, T.plusSeconds(2)),
                new AttemptPoint("r1", "intake", 3, false, true, T.plusSeconds(6)),
                new AttemptPoint("r1", "design", 4, true, false, T.plusSeconds(7)),
                new AttemptPoint("r2", "intake", 5, true, false, T),
                new AttemptPoint("r2", "intake", 6, false, true, T.plusSeconds(2)),
                new AttemptPoint("r2", "tests", 7, false, false, T)); // cancelled: neither
        MetricsCalculator.Mttr mttr = MetricsCalculator.mttr(attempts);
        assertThat(mttr.recoveryMillis()).containsExactlyInAnyOrder(6000L, 2000L);
        assertThat(mttr.meanMillis()).isEqualTo(4000);
        assertThat(mttr.unrecovered()).isEqualTo(1);
    }
}
