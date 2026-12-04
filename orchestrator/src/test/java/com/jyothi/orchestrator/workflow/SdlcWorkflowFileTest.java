package com.jyothi.orchestrator.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import java.io.InputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Keeps workflows/sdlc.yml consistent with docs/ARCHITECTURE.md (the DAG shape the docs describe). Generic graph
 * validation lives in {@code WorkflowValidator}; see {@code WorkflowValidatorTest}.
 */
class SdlcWorkflowFileTest {

    private final Map<String, List<String>> dependsOn = new LinkedHashMap<>();
    private final Map<String, JsonNode> stages = new LinkedHashMap<>();

    @BeforeEach
    void load() throws Exception {
        try (InputStream in = getClass().getResourceAsStream("/workflows/sdlc.yml")) {
            JsonNode root = new ObjectMapper(new YAMLFactory()).readTree(in);
            for (JsonNode stage : root.path("stages")) {
                String id = stage.path("id").asText();
                assertThat(stages.put(id, stage)).as("duplicate stage id %s", id).isNull();
                List<String> deps = new ArrayList<>();
                stage.path("dependsOn").forEach(d -> deps.add(d.asText()));
                dependsOn.put(id, deps);
            }
        }
    }

    @Test
    void everyDependencyIsAKnownStage() {
        dependsOn.forEach((id, deps) -> assertThat(stages.keySet()).as("deps of %s", id).containsAll(deps));
    }

    @Test
    void graphIsAcyclicWithASingleEntryAndExit() {
        Map<String, Integer> inDegree = new HashMap<>();
        dependsOn.forEach((id, deps) -> inDegree.put(id, deps.size()));
        Deque<String> ready = new ArrayDeque<>();
        inDegree.forEach((id, n) -> { if (n == 0) ready.add(id); });
        assertThat(ready).containsExactly("intake");

        List<String> order = new ArrayList<>();
        while (!ready.isEmpty()) {
            String id = ready.poll();
            order.add(id);
            dependsOn.forEach((other, deps) -> {
                if (deps.contains(id) && inDegree.merge(other, -1, Integer::sum) == 0) {
                    ready.add(other);
                }
            });
        }
        assertThat(order).as("topological order covers every stage (no cycles)").hasSameSizeAs(stages.keySet());
        assertThat(order.get(order.size() - 1)).isEqualTo("final-approval");
    }

    @Test
    void testsDocsAndPolicyScanRunInParallelAndJoin() {
        for (String parallel : List.of("tests", "docs", "policy-scan")) {
            assertThat(dependsOn.get(parallel)).containsExactly("implementation");
        }
        assertThat(dependsOn.get("join")).containsExactlyInAnyOrder("tests", "docs", "policy-scan");
    }

    @Test
    void approvalSettingsAreValidAndHumanCheckpointsExist() {
        Set<String> allowed = Set.of("always", "when-high-impact", "never");
        stages.forEach((id, stage) -> {
            if (stage.has("requiresApproval")) {
                assertThat(allowed).as("requiresApproval of %s", id).contains(stage.get("requiresApproval").asText());
            }
        });
        assertThat(stages.get("design-approval").path("requiresApproval").asText()).isEqualTo("when-high-impact");
        assertThat(stages.get("final-approval").path("requiresApproval").asText()).isEqualTo("always");
    }

    @Test
    void writeScopesStayInsideService() {
        stages.forEach((id, stage) -> stage.path("writeScope")
                .forEach(path -> assertThat(path.asText()).as("writeScope of %s", id).startsWith("service/")));
    }
}
