package com.jyothi.orchestrator.gate;

import com.fasterxml.jackson.databind.JsonNode;
import com.jyothi.orchestrator.artifact.ArtifactRef;
import com.jyothi.orchestrator.workspace.CommandResult;
import com.jyothi.orchestrator.workspace.Workspace;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiFunction;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The non-policy gates referenced by {@code sdlc.yml}. Policy gates live in {@code policy}. */
@Configuration
public class CoreGates {

    /** Required fields (dotted paths) per artifact key, for {@code schema-valid:<key>}. */
    static final Map<String, List<String>> SCHEMAS = Map.of(
            "requirement-spec", List.of("summary"),
            "impact-report", List.of("highImpact.schemaMigration", "highImpact.security", "highImpact.newDependency"));

    static Gate gate(String name, BiFunction<GateContext, String, GateResult> check) {
        return gate(name, false, check);
    }

    static Gate gate(String name, boolean parameterized, BiFunction<GateContext, String, GateResult> check) {
        return new Gate() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public boolean parameterized() {
                return parameterized;
            }

            @Override
            public GateResult evaluate(GateContext context, String argument) {
                return check.apply(context, argument);
            }
        };
    }

    @Bean
    Gate requirementPresent() {
        return gate("requirement-present", (ctx, arg) -> ctx.artifact("requirement")
                .filter(r -> !r.content().path("text").asText("").isBlank())
                .map(r -> GateResult.pass())
                .orElse(GateResult.fail("requirement-present", "the run has no requirement text")));
    }

    @Bean
    Gate artifactPresent() {
        return gate("artifact-present", true, (ctx, key) -> ctx.artifact(key).isPresent()
                ? GateResult.pass()
                : GateResult.fail("artifact-present", "required artifact '" + key + "' was not produced"));
    }

    @Bean
    Gate schemaValid() {
        return gate("schema-valid", true, (ctx, key) -> {
            Optional<ArtifactRef> artifact = ctx.artifact(key);
            if (artifact.isEmpty()) {
                return GateResult.fail("schema-valid", "artifact '" + key + "' is missing");
            }
            List<String> required = SCHEMAS.get(key);
            if (required == null) {
                return GateResult.fail("schema-valid", "no schema is registered for '" + key + "'");
            }
            List<String> missing = required.stream().filter(path -> at(artifact.get().content(), path).isMissingNode()).toList();
            return missing.isEmpty() ? GateResult.pass()
                    : GateResult.fail("schema-valid", key + " is missing required fields " + missing);
        });
    }

    @Bean
    Gate noOpenClarifications() {
        return gate("no-open-clarifications", (ctx, arg) -> {
            int open = ctx.artifact("ambiguity-report").map(r -> r.content().path("openQuestions").size()).orElse(0);
            return open == 0 ? GateResult.pass()
                    : GateResult.fail("no-open-clarifications", open + " clarification question(s) are unanswered");
        });
    }

    @Bean
    Gate designApprovedOrSkipped() {
        return gate("design-approved-or-skipped", (ctx, arg) -> {
            String state = ctx.stageStates().get("design-approval");
            return Set.of("SUCCEEDED", "SKIPPED").contains(state) ? GateResult.pass()
                    : GateResult.fail("design-approved-or-skipped", "design-approval is " + state);
        });
    }

    @Bean
    Gate worktreeClean(Workspace workspace) {
        return gate("worktree-clean", (ctx, arg) -> ctx.handle() == null || workspace.isClean(ctx.handle())
                ? GateResult.pass()
                : GateResult.fail("worktree-clean", "the worktree has changes before the agent started"));
    }

    @Bean
    Gate compiles(Workspace workspace) {
        return gate("builtin:compiles", (ctx, arg) -> {
            if (ctx.handle() == null) {
                return GateResult.pass();
            }
            CommandResult result = workspace.compile(ctx.handle());
            return result.success() ? GateResult.pass()
                    : GateResult.fail("compiles", result.summary() + ": " + result.failures());
        });
    }

    @Bean
    Gate mergedCleanly() {
        return gate("merged-cleanly", (ctx, arg) -> ctx.artifact("merge-result")
                .filter(m -> m.content().path("clean").asBoolean(false))
                .map(m -> GateResult.pass())
                .orElseGet(() -> GateResult.fail("merged-cleanly", "merge conflicts: "
                        + ctx.artifact("merge-result").map(m -> m.content().path("conflicts").toString()).orElse("no merge-result"))));
    }

    @Bean
    Gate buildGreen() {
        return gate("build-green", (ctx, arg) -> ctx.artifact("validation-report")
                .filter(v -> v.content().path("green").asBoolean(false))
                .map(v -> GateResult.pass())
                .orElseGet(() -> GateResult.fail("build-green", "build is not green: "
                        + ctx.artifact("validation-report").map(v -> v.content().path("failures").toString()).orElse("no validation-report"))));
    }

    @Bean
    Gate policyClean() {
        return gate("policy-clean", (ctx, arg) -> {
            Optional<ArtifactRef> report = ctx.artifact("policy-report");
            if (report.isEmpty()) {
                return GateResult.fail("policy-clean", "no policy-report");
            }
            if (report.get().content().path("violations").size() > 0) {
                return GateResult.fail("policy-clean", "policy-report has violations");
            }
            String scan = ctx.stageStates().get("policy-scan");
            return scan == null || "SUCCEEDED".equals(scan) ? GateResult.pass()
                    : GateResult.fail("policy-clean", "policy-scan is " + scan);
        });
    }

    @Bean
    Gate prOpen() {
        return gate("pr-open", (ctx, arg) -> ctx.artifact("pull-request")
                .filter(pr -> "open".equals(pr.content().path("state").asText()))
                .map(pr -> GateResult.pass())
                .orElse(GateResult.fail("pr-open", "no open pull request")));
    }

    static JsonNode at(JsonNode node, String dottedPath) {
        JsonNode current = node;
        for (String part : dottedPath.split("\\.")) {
            current = current.path(part);
        }
        return current;
    }
}
