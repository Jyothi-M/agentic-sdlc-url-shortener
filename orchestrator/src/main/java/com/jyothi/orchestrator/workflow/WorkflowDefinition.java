package com.jyothi.orchestrator.workflow;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * A parsed workflow: the DAG of stages. Graph queries (topological order, ancestors, descendants) assume
 * the definition has passed {@link WorkflowValidator}; on a cyclic graph {@link #topologicalOrder()}
 * returns only the acyclic part.
 *
 * @param sha256 hash of the YAML source; together with name and version it identifies what a run pinned
 */
public record WorkflowDefinition(String name, int version, String sha256, String source, List<StageDefinition> stages) {

    public WorkflowDefinition {
        stages = List.copyOf(stages);
    }

    public Optional<StageDefinition> find(String id) {
        return stages.stream().filter(s -> s.id().equals(id)).findFirst();
    }

    public StageDefinition stage(String id) {
        return find(id).orElseThrow(() -> new IllegalArgumentException("unknown stage " + id));
    }

    public List<String> ids() {
        return stages.stream().map(StageDefinition::id).toList();
    }

    /** Stages that list {@code id} in their {@code dependsOn}, in declaration order. */
    public List<String> dependents(String id) {
        return stages.stream().filter(s -> s.dependsOn().contains(id)).map(StageDefinition::id).toList();
    }

    /** Kahn's algorithm; ties broken by declaration order, so the order is deterministic. */
    public List<String> topologicalOrder() {
        Map<String, Integer> inDegree = new LinkedHashMap<>();
        stages.forEach(s -> inDegree.put(s.id(), (int) s.dependsOn().stream().filter(d -> find(d).isPresent()).count()));
        List<String> order = new ArrayList<>();
        Deque<String> ready = new ArrayDeque<>();
        inDegree.forEach((id, n) -> {
            if (n == 0) {
                ready.add(id);
            }
        });
        while (!ready.isEmpty()) {
            String id = ready.poll();
            order.add(id);
            for (String dependent : dependents(id)) {
                if (inDegree.merge(dependent, -1, Integer::sum) == 0) {
                    ready.add(dependent);
                }
            }
        }
        return order;
    }

    public List<String> reverseTopologicalOrder() {
        List<String> order = new ArrayList<>(topologicalOrder());
        Collections.reverse(order);
        return order;
    }

    /** {@code id} and everything downstream of it, in topological order: the set a re-plan from {@code id} redoes. */
    public List<String> descendantsInclusive(String id) {
        Set<String> found = new LinkedHashSet<>();
        Deque<String> todo = new ArrayDeque<>(List.of(id));
        while (!todo.isEmpty()) {
            String next = todo.poll();
            if (found.add(next)) {
                todo.addAll(dependents(next));
            }
        }
        return topologicalOrder().stream().filter(found::contains).toList();
    }

    /** Everything upstream of {@code id} (excluding it). */
    public Set<String> ancestors(String id) {
        Set<String> found = new LinkedHashSet<>();
        Deque<String> todo = new ArrayDeque<>(stage(id).dependsOn());
        while (!todo.isEmpty()) {
            String next = todo.poll();
            if (found.add(next)) {
                find(next).ifPresent(s -> todo.addAll(s.dependsOn()));
            }
        }
        return found;
    }

    public List<String> entries() {
        return stages.stream().filter(s -> s.dependsOn().isEmpty()).map(StageDefinition::id).toList();
    }
}
