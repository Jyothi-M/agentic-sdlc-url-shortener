package com.jyothi.orchestrator.metrics;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** Pure metric arithmetic (docs/ARCHITECTURE.md §15), unit-tested without a database. */
public final class MetricsCalculator {

    private MetricsCalculator() {}

    /** Nearest-rank percentile: the smallest value with at least {@code p} of the values ≤ it. */
    public static long percentile(List<Long> values, double p) {
        if (values.isEmpty()) {
            throw new IllegalArgumentException("no values");
        }
        List<Long> sorted = values.stream().sorted().toList();
        int rank = (int) Math.ceil(p * sorted.size());
        return sorted.get(Math.max(0, Math.min(sorted.size(), rank) - 1));
    }

    /** An attempt, as far as MTTR is concerned. */
    public record AttemptPoint(String runId, String stageId, long order, boolean failed, boolean succeeded, Instant finishedAt) {}

    /** @param recoveryMillis one entry per failure episode that recovered */
    public record Mttr(List<Long> recoveryMillis, int unrecovered) {
        public Long meanMillis() {
            return recoveryMillis.isEmpty() ? null
                    : Math.round(recoveryMillis.stream().mapToLong(Long::longValue).average().orElse(0));
        }
    }

    /**
     * Episodes per (run, stage): from the first failed attempt to the next success of the same stage. Episodes that
     * never recovered are counted separately. Cancelled attempts are neither failures nor successes.
     */
    public static Mttr mttr(List<AttemptPoint> attempts) {
        Map<String, List<AttemptPoint>> byStage = attempts.stream()
                .collect(Collectors.groupingBy(a -> a.runId() + "/" + a.stageId()));
        List<Long> recoveries = new ArrayList<>();
        int unrecovered = 0;
        for (List<AttemptPoint> stage : byStage.values()) {
            List<AttemptPoint> ordered = stage.stream().sorted(Comparator.comparingLong(AttemptPoint::order)).toList();
            Instant episodeStart = null;
            for (AttemptPoint a : ordered) {
                if (a.failed() && episodeStart == null) {
                    episodeStart = a.finishedAt();
                } else if (a.succeeded() && episodeStart != null) {
                    recoveries.add(Duration.between(episodeStart, a.finishedAt()).toMillis());
                    episodeStart = null;
                }
            }
            if (episodeStart != null) {
                unrecovered++;
            }
        }
        return new Mttr(recoveries, unrecovered);
    }
}
