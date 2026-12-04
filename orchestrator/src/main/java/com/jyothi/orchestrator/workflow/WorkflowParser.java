package com.jyothi.orchestrator.workflow;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import com.jyothi.orchestrator.common.Json;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.convert.DurationStyle;

/** Parses {@code sdlc.yml}, merging {@code defaults} into every stage. Structural errors throw; graph checks are the validator's. */
public final class WorkflowParser {

    private static final ObjectMapper YAML = new ObjectMapper(new YAMLFactory());

    private WorkflowParser() {}

    public static WorkflowDefinition parse(String yaml) {
        JsonNode root;
        try {
            root = YAML.readTree(yaml);
        } catch (Exception e) {
            throw new InvalidWorkflowException("not valid YAML: " + e.getMessage());
        }
        if (root == null || !root.isObject()) {
            throw new InvalidWorkflowException("workflow must be a YAML mapping");
        }
        String name = text(root, "name", null);
        if (name == null || name.isBlank()) {
            throw new InvalidWorkflowException("workflow name is required");
        }
        int version = root.path("version").asInt(0);
        if (version < 1) {
            throw new InvalidWorkflowException("workflow version must be a positive integer");
        }
        JsonNode defaults = root.path("defaults");
        List<StageDefinition> stages = new ArrayList<>();
        for (JsonNode stage : root.path("stages")) {
            stages.add(stage(stage, defaults));
        }
        if (stages.isEmpty()) {
            throw new InvalidWorkflowException("workflow has no stages");
        }
        return new WorkflowDefinition(name, version, Json.sha256(yaml), yaml, stages);
    }

    private static StageDefinition stage(JsonNode node, JsonNode defaults) {
        String id = text(node, "id", null);
        if (id == null || id.isBlank()) {
            throw new InvalidWorkflowException("every stage needs an id");
        }
        try {
            ObjectNode retry = Json.object();
            merge(retry, defaults.path("retry"));
            merge(retry, node.path("retry"));
            JsonNode backoff = retry.path("backoff");
            RetryPolicy retryPolicy = new RetryPolicy(
                    retry.path("maxAttempts").asInt(1),
                    duration(backoff.path("initial").asText("0s")),
                    backoff.path("multiplier").asDouble(1.0),
                    duration(backoff.path("max").asText("0s")));
            return new StageDefinition(
                    id,
                    Json.strings(node.path("dependsOn")),
                    text(node, "agent", StageDefinition.NO_AGENT),
                    text(node, "fallbackAgent", null),
                    Json.strings(node.path("entryGates")),
                    Json.strings(node.path("exitGates")),
                    retryPolicy,
                    ApprovalMode.parse(text(node, "requiresApproval", text(defaults, "requiresApproval", "never"))),
                    duration(text(node, "timeout", text(defaults, "timeout", "10m"))),
                    text(node, "rollback", text(defaults, "rollback", StageDefinition.NO_ROLLBACK)),
                    text(node, "reworkTarget", null),
                    Json.strings(node.path("writeScope")),
                    text(node.path("onFailure"), "replanFrom", null),
                    text(node, "feedbackArtifact", id + "-feedback"),
                    text(node, "afterAgent", null));
        } catch (InvalidWorkflowException e) {
            throw new InvalidWorkflowException("stage " + id + ": " + e.getMessage());
        } catch (IllegalArgumentException e) {
            throw new InvalidWorkflowException("stage " + id + ": " + e.getMessage());
        }
    }

    private static void merge(ObjectNode target, JsonNode source) {
        if (!source.isObject()) {
            return;
        }
        source.fields().forEachRemaining(field -> {
            JsonNode existing = target.get(field.getKey());
            if (existing instanceof ObjectNode existingObject && field.getValue().isObject()) {
                merge(existingObject, field.getValue());
            } else {
                target.set(field.getKey(), field.getValue().deepCopy());
            }
        });
    }

    private static String text(JsonNode node, String field, String fallback) {
        JsonNode value = node.path(field);
        return value.isMissingNode() || value.isNull() ? fallback : value.asText();
    }

    private static Duration duration(String value) {
        return DurationStyle.detectAndParse(value);
    }
}
