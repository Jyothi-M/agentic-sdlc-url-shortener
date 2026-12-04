package com.jyothi.orchestrator.metrics;

import com.jyothi.orchestrator.common.ApiErrors.BadRequestException;
import com.jyothi.orchestrator.common.AppClock;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.springframework.boot.convert.DurationStyle;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * {@code GET /api/v1/metrics/summary}: computed from persisted runs, attempts and decisions, so it survives restarts.
 * Covers runs created in the window. Durations are in milliseconds ({@code …Ms}); MTTR also as ISO-8601.
 */
@Service
public class MetricsSummaryService {

    private static final Set<String> TERMINAL = Set.of("SUCCEEDED", "FAILED", "HALTED", "ROLLED_BACK");

    private final JdbcClient jdbc;
    private final AppClock clock;

    MetricsSummaryService(JdbcClient jdbc, AppClock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    record RunRow(String id, String state, Instant createdAt, Instant finishedAt, long humanWaitMs, int retries,
                  int replans) {}

    public Map<String, Object> summary(String since) {
        Duration window;
        try {
            window = DurationStyle.detectAndParse(since == null || since.isBlank() ? "30d" : since);
        } catch (IllegalArgumentException e) {
            throw new BadRequestException("since must be a duration such as 24h, 7d, 30d or PT12H");
        }
        Instant from = clock.instant().minus(window);
        List<RunRow> runs = jdbc.sql("""
                select id::text, state, created_at, finished_at, human_wait_ms, retries_used, replans_used
                from workflow_run where created_at >= ?""")
                .param(Timestamp.from(from))
                .query((rs, i) -> new RunRow(rs.getString(1), rs.getString(2), rs.getTimestamp(3).toInstant(),
                        rs.getTimestamp(4) == null ? null : rs.getTimestamp(4).toInstant(), rs.getLong(5), rs.getInt(6),
                        rs.getInt(7)))
                .list();
        List<RunRow> terminal = runs.stream().filter(r -> TERMINAL.contains(r.state()) && r.finishedAt() != null).toList();
        Set<String> terminalIds = new java.util.HashSet<>();
        terminal.forEach(r -> terminalIds.add(r.id()));

        Map<String, Integer> fallbacks = new HashMap<>();
        Map<String, List<Long>> stageLatencies = new TreeMap<>();
        List<MetricsCalculator.AttemptPoint> points = new ArrayList<>();
        jdbc.sql("""
                select a.id, a.run_id::text, a.stage_id, a.fallback, a.outcome, a.started_at, a.finished_at
                from stage_attempt a join workflow_run r on r.id = a.run_id where r.created_at >= ? order by a.id""")
                .param(Timestamp.from(from))
                .query(rs -> {
                    String runId = rs.getString(2);
                    String outcome = rs.getString(5);
                    Instant started = rs.getTimestamp(6).toInstant();
                    Instant finished = rs.getTimestamp(7) == null ? null : rs.getTimestamp(7).toInstant();
                    if (rs.getBoolean(4)) {
                        fallbacks.merge(runId, 1, Integer::sum);
                    }
                    boolean succeeded = outcome.equals("SUCCEEDED") || outcome.equals("NEEDS_HUMAN");
                    if (finished != null) {
                        points.add(new MetricsCalculator.AttemptPoint(runId, rs.getString(3), rs.getLong(1),
                                outcome.equals("FAILED"), succeeded, finished));
                        if (outcome.equals("SUCCEEDED")) {
                            stageLatencies.computeIfAbsent(rs.getString(3), k -> new ArrayList<>())
                                    .add(Duration.between(started, finished).toMillis());
                        }
                    }
                });
        Map<String, Integer> compensations = new HashMap<>();
        jdbc.sql("""
                select d.run_id::text, count(*) from decision d join workflow_run r on r.id = d.run_id
                where r.created_at >= ? and d.type = 'ROLLBACK' group by d.run_id""")
                .param(Timestamp.from(from))
                .query(rs -> {
                    compensations.put(rs.getString(1), rs.getInt(2));
                });

        int n = terminal.size();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("since", since == null || since.isBlank() ? "30d" : since);
        out.put("from", from);
        out.put("totalRuns", runs.size());
        out.put("terminalRuns", n);
        out.put("successRate", n == 0 ? null : ratio(terminal.stream().filter(r -> r.state().equals("SUCCEEDED")).count(), n));
        out.put("retriesPerRun", n == 0 ? null : ratio(terminal.stream().mapToInt(RunRow::retries).sum(), n));
        out.put("fallbacksPerRun", n == 0 ? null : ratio(terminal.stream().mapToInt(r -> fallbacks.getOrDefault(r.id(), 0)).sum(), n));
        out.put("replansPerRun", n == 0 ? null : ratio(terminal.stream().mapToInt(RunRow::replans).sum(), n));
        long withCompensation = terminal.stream().filter(r -> compensations.getOrDefault(r.id(), 0) > 0).count();
        out.put("rollbackFrequency", n == 0 ? null : ratio(withCompensation, n));
        out.put("totalCompensations", terminal.stream().mapToInt(r -> compensations.getOrDefault(r.id(), 0)).sum());

        MetricsCalculator.Mttr mttr = MetricsCalculator.mttr(points.stream()
                .filter(p -> terminalIds.contains(p.runId())).toList());
        Map<String, Object> mttrOut = new LinkedHashMap<>();
        Long mean = mttr.meanMillis();
        mttrOut.put("mean", mean == null ? null : Duration.ofMillis(mean).toString());
        mttrOut.put("meanMs", mean);
        mttrOut.put("recovered", mttr.recoveryMillis().size());
        mttrOut.put("unrecovered", mttr.unrecovered());
        out.put("mttr", mttrOut);
        out.put("unrecoveredFailures", mttr.unrecovered());

        Map<String, Object> e2e = new LinkedHashMap<>();
        e2e.put("withHumanWait", latency(terminal.stream()
                .map(r -> Duration.between(r.createdAt(), r.finishedAt()).toMillis()).toList()));
        e2e.put("withoutHumanWait", latency(terminal.stream()
                .map(r -> Duration.between(r.createdAt(), r.finishedAt()).toMillis() - r.humanWaitMs()).toList()));
        out.put("endToEndLatency", e2e);

        Map<String, Object> stages = new LinkedHashMap<>();
        stageLatencies.forEach((stage, values) -> {
            Map<String, Object> v = new LinkedHashMap<>();
            v.put("p50Ms", MetricsCalculator.percentile(values, 0.50));
            v.put("p95Ms", MetricsCalculator.percentile(values, 0.95));
            v.put("count", values.size());
            stages.put(stage, v);
        });
        out.put("stageLatency", stages);

        Map<String, Long> byOutcome = new TreeMap<>();
        terminal.forEach(r -> byOutcome.merge(r.state().toLowerCase(), 1L, Long::sum));
        out.put("runsByOutcome", byOutcome);
        return out;
    }

    private static Map<String, Object> latency(List<Long> values) {
        Map<String, Object> v = new LinkedHashMap<>();
        if (values.isEmpty()) {
            return v;
        }
        v.put("p50Ms", MetricsCalculator.percentile(values, 0.50));
        v.put("p95Ms", MetricsCalculator.percentile(values, 0.95));
        v.put("maxMs", values.stream().mapToLong(Long::longValue).max().orElse(0));
        return v;
    }

    private static double ratio(long a, long b) {
        return Math.round(a * 10_000.0 / b) / 10_000.0;
    }
}
