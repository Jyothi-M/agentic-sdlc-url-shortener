package com.jyothi.orchestrator.agent.claude;

import com.fasterxml.jackson.databind.JsonNode;
import com.jyothi.orchestrator.common.Json;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The artifact schema of every Claude Code stage: which artifact keys the final fenced JSON block must contain and
 * which fields (with JSON types) each needs. Only these keys become artifacts, so an agent can never forge an
 * engine artifact such as {@code merge-result} or {@code pull-request}.
 */
public final class StageOutputs {

    enum Type { STRING, BOOLEAN, ARRAY, OBJECT }

    record Field(String path, Type type) {}

    /** stage id → artifact key → required fields. */
    static final Map<String, Map<String, List<Field>>> SCHEMAS = schemas();

    private static final Pattern FENCED_JSON = Pattern.compile("```json[ \\t]*\\r?\\n(.*?)\\r?\\n[ \\t]*```", Pattern.DOTALL);
    private static final Set<String> RISK_LEVELS = Set.of("low", "medium", "high");

    private StageOutputs() {}

    private static Map<String, Map<String, List<Field>>> schemas() {
        Map<String, Map<String, List<Field>>> s = new LinkedHashMap<>();
        s.put("intake", Map.of("requirement-spec", List.of(
                new Field("summary", Type.STRING), new Field("acceptanceCriteria", Type.ARRAY),
                // the readings intake chose where the requirement allowed several; ambiguity-check asks about the inferred ones
                new Field("interpretations", Type.ARRAY))));
        s.put("ambiguity-check", Map.of("ambiguity-report", List.of(new Field("openQuestions", Type.ARRAY))));
        s.put("impact-analysis", Map.of("impact-report", List.of(
                new Field("highImpact.schemaMigration", Type.BOOLEAN),
                new Field("highImpact.security", Type.BOOLEAN),
                new Field("highImpact.newDependency", Type.BOOLEAN),
                new Field("rationale", Type.STRING),
                new Field("declaredDependencies", Type.ARRAY))));
        s.put("design", Map.of("design-doc", List.of(new Field("markdown", Type.STRING))));
        s.put("implementation", Map.of("implementation-report", List.of(new Field("summary", Type.STRING))));
        s.put("tests", Map.of("tests-report", List.of(new Field("summary", Type.STRING))));
        s.put("docs", Map.of("docs-report", List.of(new Field("summary", Type.STRING))));
        Map<String, List<Field>> release = new LinkedHashMap<>();
        release.put("release-checklist", List.of(new Field("items", Type.ARRAY)));
        release.put("risk-summary", List.of(new Field("risk", Type.STRING), new Field("summary", Type.STRING)));
        s.put("release-readiness", release);
        return Map.copyOf(s);
    }

    /**
     * What a stage produced: its artifacts (schema keys only) and the decisions it reported.
     *
     * @param decisions {@code {summary, rationale}} objects
     */
    record Parsed(Map<String, JsonNode> artifacts, List<JsonNode> decisions) {}

    /** Either the parsed output or the reasons it was rejected (fed back to the next attempt). */
    record Outcome(Parsed parsed, List<String> problems) {
        boolean valid() {
            return problems.isEmpty();
        }
    }

    static boolean known(String stageId) {
        return SCHEMAS.containsKey(stageId);
    }

    /** The last {@code ```json} block of the agent's final message, or empty. */
    static Optional<String> lastJsonBlock(String text) {
        if (text == null) {
            return Optional.empty();
        }
        Matcher m = FENCED_JSON.matcher(text);
        String last = null;
        while (m.find()) {
            last = m.group(1);
        }
        return Optional.ofNullable(last);
    }

    /** Extracts and validates the final fenced JSON block of {@code resultText} against the stage's schema. */
    static Outcome parse(String stageId, String resultText) {
        Map<String, List<Field>> schema = SCHEMAS.get(stageId);
        if (schema == null) {
            return new Outcome(null, List.of("no output schema is registered for stage '" + stageId + "'"));
        }
        Optional<String> block = lastJsonBlock(resultText);
        if (block.isEmpty()) {
            return new Outcome(null, List.of("the final message has no fenced ```json block; end your answer with one "
                    + "containing the keys " + schema.keySet()));
        }
        JsonNode root;
        try {
            root = Json.parse(block.get());
        } catch (IllegalArgumentException e) {
            return new Outcome(null, List.of("the final ```json block is not valid JSON: " + e.getMessage()));
        }
        if (root == null || !root.isObject()) {
            return new Outcome(null, List.of("the final ```json block must be a JSON object with the keys " + schema.keySet()));
        }
        List<String> problems = new ArrayList<>();
        Map<String, JsonNode> artifacts = new LinkedHashMap<>();
        schema.forEach((key, fields) -> {
            JsonNode artifact = root.get(key);
            if (artifact == null || !artifact.isObject()) {
                problems.add("missing object '" + key + "'");
                return;
            }
            for (Field f : fields) {
                JsonNode value = at(artifact, f.path());
                if (!matches(value, f.type())) {
                    problems.add(key + "." + f.path() + " must be " + article(f.type()));
                }
            }
            problems.addAll(extraChecks(key, artifact));
            artifacts.put(key, artifact);
        });
        List<JsonNode> decisions = new ArrayList<>();
        JsonNode reported = root.path("decisions");
        if (!reported.isMissingNode() && !reported.isArray()) {
            problems.add("decisions must be an array");
        }
        for (JsonNode d : reported) {
            if (!d.path("summary").isTextual()) {
                problems.add("every decision needs a string 'summary'");
            } else {
                decisions.add(d);
            }
        }
        return problems.isEmpty() ? new Outcome(new Parsed(artifacts, decisions), List.of()) : new Outcome(null, problems);
    }

    private static List<String> extraChecks(String key, JsonNode artifact) {
        List<String> problems = new ArrayList<>();
        switch (key) {
            case "ambiguity-report" -> {
                for (JsonNode q : artifact.path("openQuestions")) {
                    if (!q.path("id").isTextual() || !q.path("text").isTextual()) {
                        problems.add("every ambiguity-report.openQuestions entry needs string 'id' and 'text'");
                        break;
                    }
                }
            }
            case "impact-report" -> {
                for (JsonNode d : artifact.path("declaredDependencies")) {
                    if (!d.isTextual() || !d.asText().matches("[\\w.\\-]+:[\\w.\\-]+")) {
                        problems.add("impact-report.declaredDependencies entries must be 'groupId:artifactId' strings");
                        break;
                    }
                }
            }
            case "risk-summary" -> {
                if (artifact.path("risk").isTextual() && !RISK_LEVELS.contains(artifact.path("risk").asText())) {
                    problems.add("risk-summary.risk must be one of " + RISK_LEVELS);
                }
            }
            default -> { }
        }
        return problems;
    }

    private static JsonNode at(JsonNode node, String dottedPath) {
        JsonNode current = node;
        for (String part : dottedPath.split("\\.")) {
            current = current.path(part);
        }
        return current;
    }

    private static boolean matches(JsonNode value, Type type) {
        return switch (type) {
            case STRING -> value.isTextual() && !value.asText().isBlank();
            case BOOLEAN -> value.isBoolean();
            case ARRAY -> value.isArray();
            case OBJECT -> value.isObject();
        };
    }

    private static String article(Type type) {
        return switch (type) {
            case STRING -> "a non-empty string";
            case BOOLEAN -> "a boolean";
            case ARRAY -> "an array";
            case OBJECT -> "an object";
        };
    }
}
