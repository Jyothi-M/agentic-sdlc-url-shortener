package com.jyothi.orchestrator.agent.claude;

import com.jyothi.orchestrator.agent.Feedback;
import com.jyothi.orchestrator.agent.StageContext;
import com.jyothi.orchestrator.artifact.ArtifactRef;
import com.jyothi.orchestrator.common.Json;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Comparator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Per-stage prompts from {@code classpath:prompts/<stage>.md}, filled from the {@link StageContext}. Placeholders:
 * {@code {{requirement}}}, {@code {{artifacts}}} (every upstream artifact version), {@code {{feedback}}} (earlier
 * attempts' findings, human feedback, validation failures), {@code {{writeScope}}}, {@code {{stage}}},
 * {@code {{generation}}}, {@code {{attempt}}}. {@code _rules-<profile>.md} is appended, and {@code _conservative.md}
 * for the conservative fallback. Prompts never contain credentials: only the requirement and artifacts.
 */
public class PromptTemplates {

    /** Artifacts larger than this are truncated in the prompt (the agent can read the repository itself). */
    static final int MAX_ARTIFACT_CHARS = 20_000;

    private final Map<String, String> cache = new ConcurrentHashMap<>();

    public String render(StageContext ctx, ClaudeProfile profile) {
        String stageId = ctx.stage().id();
        StringBuilder prompt = new StringBuilder(load("prompts/" + stageId + ".md"));
        prompt.append("\n\n").append(load("prompts/_rules-" + profile.rules() + ".md"));
        if (profile == ClaudeProfile.CONSERVATIVE) {
            prompt.append("\n\n").append(load("prompts/_conservative.md"));
        }
        return prompt.toString()
                .replace("{{stage}}", stageId)
                .replace("{{generation}}", String.valueOf(ctx.generation()))
                .replace("{{attempt}}", String.valueOf(ctx.attempt()))
                .replace("{{writeScope}}", ctx.stage().writeScope().isEmpty() ? "(read-only stage)"
                        : String.join(", ", ctx.stage().writeScope()))
                .replace("{{feedback}}", feedback(ctx))
                .replace("{{artifacts}}", artifacts(ctx))
                .replace("{{requirement}}", ctx.requirement().strip());
    }

    private static String artifacts(StageContext ctx) {
        if (ctx.artifacts().isEmpty()) {
            return "_none_";
        }
        StringBuilder b = new StringBuilder();
        ctx.artifacts().values().stream()
                .sorted(Comparator.comparing(ArtifactRef::key))
                .forEach(a -> {
                    String json = Json.MAPPER.valueToTree(a.content()).toPrettyString();
                    if (json.length() > MAX_ARTIFACT_CHARS) {
                        json = json.substring(0, MAX_ARTIFACT_CHARS) + "\n… (truncated)";
                    }
                    b.append("### ").append(a.label())
                            .append(a.producedByStage() != null ? " (from stage " + a.producedByStage() + ")"
                                    : a.actor() != null ? " (from " + a.actor() + ")" : "")
                            .append("\n\n```json\n").append(json).append("\n```\n\n");
                });
        return b.toString().strip();
    }

    private static String feedback(StageContext ctx) {
        if (ctx.feedback().isEmpty()) {
            return "_none: this is the first attempt_";
        }
        StringBuilder b = new StringBuilder();
        for (Feedback f : ctx.feedback()) {
            b.append("- **").append(f.source()).append("**: ").append(f.summary() == null ? "" : f.summary().strip());
            if (f.details() != null && !f.details().isMissingNode() && !f.details().isNull() && !f.details().isEmpty()) {
                String json = f.details().toPrettyString();
                if (json.length() > MAX_ARTIFACT_CHARS) {
                    json = json.substring(0, MAX_ARTIFACT_CHARS) + "\n… (truncated)";
                }
                b.append("\n\n  ```json\n").append(json.indent(2).stripTrailing()).append("\n  ```");
            }
            b.append('\n');
        }
        return b.toString().strip();
    }

    String load(String resource) {
        return cache.computeIfAbsent(resource, r -> {
            try (InputStream in = PromptTemplates.class.getClassLoader().getResourceAsStream(r)) {
                if (in == null) {
                    throw new IllegalStateException("missing prompt template classpath:" + r);
                }
                return new String(in.readAllBytes(), StandardCharsets.UTF_8).strip();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
    }
}
