package com.jyothi.orchestrator.artifact;

import com.jyothi.orchestrator.common.AppClock;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/** Records decisions and walks lineage: artifact ← decision ← input artifacts ← … */
@Service
public class DecisionService {

    private final DecisionRepository decisions;
    private final DecisionLinkRepository links;
    private final AppClock clock;

    DecisionService(DecisionRepository decisions, DecisionLinkRepository links, AppClock clock) {
        this.decisions = decisions;
        this.links = links;
        this.clock = clock;
    }

    public long record(UUID runId, DecisionType type, String actor, String summary, String rationale,
                       String stageId, Integer generation, Collection<Long> inputs, Collection<Long> outputs) {
        Decision saved = decisions.save(new Decision(runId, type, actor, summary, rationale, stageId, generation,
                clock.instant()));
        new LinkedHashSet<>(inputs).forEach(id -> links.save(new DecisionLink(saved.id, id, "INPUT")));
        new LinkedHashSet<>(outputs).forEach(id -> links.save(new DecisionLink(saved.id, id, "OUTPUT")));
        return saved.id;
    }

    public List<DecisionRecord> all(UUID runId) {
        Map<Long, List<DecisionLink>> byDecision = links.findByRun(runId).stream()
                .collect(Collectors.groupingBy(l -> l.decisionId));
        return decisions.findByRunIdOrderByIdAsc(runId).stream().map(d -> {
            List<DecisionLink> own = byDecision.getOrDefault(d.id, List.of());
            return new DecisionRecord(d.id, d.type, d.actor, d.summary, d.rationale, d.stageId, d.generation,
                    d.createdAt, ids(own, "INPUT"), ids(own, "OUTPUT"));
        }).toList();
    }

    /**
     * Every artifact version {@code artifactId} was derived from, following decision links upstream
     * (OUTPUT → decision → INPUT), plus the decisions on the way. The basis for "trace this PR back to the requirement".
     */
    public Lineage lineage(UUID runId, long artifactId) {
        List<DecisionRecord> all = all(runId);
        Set<Long> artifacts = new LinkedHashSet<>();
        Set<Long> visitedDecisions = new LinkedHashSet<>();
        Deque<Long> todo = new ArrayDeque<>(List.of(artifactId));
        while (!todo.isEmpty()) {
            long current = todo.poll();
            if (!artifacts.add(current)) {
                continue;
            }
            for (DecisionRecord d : all) {
                if (d.outputs().contains(current) && visitedDecisions.add(d.id())) {
                    todo.addAll(d.inputs());
                }
            }
        }
        return new Lineage(artifacts, visitedDecisions);
    }

    public record Lineage(Set<Long> artifactIds, Set<Long> decisionIds) {}

    private static List<Long> ids(List<DecisionLink> links, String role) {
        return links.stream().filter(l -> l.role.equals(role)).map(l -> l.artifactVersionId).sorted().toList();
    }
}
