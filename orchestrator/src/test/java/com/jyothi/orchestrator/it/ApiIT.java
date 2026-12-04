package com.jyothi.orchestrator.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.jyothi.orchestrator.common.Json;
import com.jyothi.orchestrator.run.RunState;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

/**
 * The REST API as the dashboard reads it (docs/ARCHITECTURE.md §16 "Response fields the dashboard reads"):
 * response shapes, X-Actor on every POST, ProblemDetail errors, OpenAPI.
 */
class ApiIT extends EngineITBase {

    private static final String HEX64 = "[0-9a-f]{64}";

    private ResultActions postJson(String path, String actor, String body) throws Exception {
        var request = post(path).contentType(MediaType.APPLICATION_JSON).content(body);
        if (actor != null) {
            request.header("X-Actor", actor);
        }
        return mvc.perform(request);
    }

    private UUID startViaApi(String requirement, String actor) throws Exception {
        String body = postJson("/api/v1/runs", actor, Json.write(Json.object().put("requirement", requirement)))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", matchesPattern("/api/v1/runs/[0-9a-f-]{36}")))
                .andReturn().getResponse().getContentAsString();
        return UUID.fromString(Json.parse(body).path("id").asText());
    }

    private String actorsOf(UUID id, String type) {
        return jdbc.sql("select string_agg(actor, ',') from audit_event where run_id = ? and type = ?")
                .params(id, type).query(String.class).single();
    }

    @Test
    void runListAndRunDetailHaveTheFieldsTheDashboardReads() throws Exception {
        UUID older = startViaApi("Add custom aliases", "carol");
        clock.advance(java.time.Duration.ofSeconds(1)); // the test clock is frozen; real runs differ in createdAt
        UUID id = startViaApi("Links should be able to expire", "alice");
        settleTo(id, RunState.AWAITING_APPROVAL);
        assertThat(actorsOf(id, "RUN_CREATED")).isEqualTo("human:alice");

        mvc.perform(get("/api/v1/runs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray())
                .andExpect(jsonPath("$[0].id").value(id.toString())) // newest first
                .andExpect(jsonPath("$[0].requirement").value("Links should be able to expire"))
                .andExpect(jsonPath("$[0].state").value("AWAITING_APPROVAL"))
                .andExpect(jsonPath("$[0].createdAt").isString())
                .andExpect(jsonPath("$[0].finishedAt").value(nullValue()))
                .andExpect(jsonPath("$[0].cleanupRequired").value(false));
        java.util.List<String> ids = Json.parse(mvc.perform(get("/api/v1/runs")).andReturn().getResponse()
                .getContentAsString()).findValuesAsText("id");
        assertThat(ids.indexOf(id.toString())).isLessThan(ids.indexOf(older.toString()));

        mvc.perform(get("/api/v1/runs/" + id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id.toString()))
                .andExpect(jsonPath("$.state").value("AWAITING_APPROVAL"))
                .andExpect(jsonPath("$.workflowName").value("sdlc"))
                .andExpect(jsonPath("$.workflowVersion").value(1))
                .andExpect(jsonPath("$.baseRef").value("v1.1-layer1"))
                .andExpect(jsonPath("$.branch", matchesPattern("sdlc/[0-9a-f]{8}-links-should-be-able-to")))
                .andExpect(jsonPath("$.cleanupRequired").value(false))
                .andExpect(jsonPath("$.auditHeadHash", matchesPattern(HEX64)))
                .andExpect(jsonPath("$.auditEventCount").isNumber())
                .andExpect(jsonPath("$.budgets.agentCalls.used").value(8))
                .andExpect(jsonPath("$.budgets.agentCalls.max").value(60))
                .andExpect(jsonPath("$.budgets.retries.used").value(0))
                .andExpect(jsonPath("$.budgets.replans.max").value(3))
                .andExpect(jsonPath("$.budgets.wallTime.used").isNumber())
                .andExpect(jsonPath("$.budgets.wallTime.max").value(7200))
                .andExpect(jsonPath("$.stages[0].stageId").value("intake"))
                .andExpect(jsonPath("$.stages[0].dependsOn").isEmpty())
                .andExpect(jsonPath("$.stages[?(@.stageId=='join')].dependsOn[*]", hasItem("policy-scan")))
                .andExpect(jsonPath("$.stages[0].state").value("SUCCEEDED"))
                .andExpect(jsonPath("$.stages[0].generation").value(1))
                .andExpect(jsonPath("$.stages[0].attempts[0].attempt").value(1))
                .andExpect(jsonPath("$.stages[0].attempts[0].agent").value("claude-code-analysis"))
                .andExpect(jsonPath("$.stages[0].attempts[0].fallback").value(false))
                .andExpect(jsonPath("$.stages[0].attempts[0].outcome").value("SUCCEEDED"))
                .andExpect(jsonPath("$.stages[0].attempts[0].startedAt").isString())
                .andExpect(jsonPath("$.stages[0].attempts[0].finishedAt").isString())
                .andExpect(jsonPath("$.stages[0].attempts[0].failureReason").value(nullValue()))
                .andExpect(jsonPath("$.pendingCheckpoint.type").value("APPROVAL"))
                .andExpect(jsonPath("$.pendingCheckpoint.stageId").value("final-approval"))
                .andExpect(jsonPath("$.pendingCheckpoint.generation").value(1))
                .andExpect(jsonPath("$.pendingCheckpoint.since").isString())
                .andExpect(jsonPath("$.pendingCheckpoint.summary").isString())
                .andExpect(jsonPath("$.pendingCheckpoint.reworkTarget").value("implementation"))
                .andExpect(jsonPath("$.pendingCheckpoint.artifacts[*].key", hasItem("pull-request")))
                .andExpect(jsonPath("$.pendingCheckpoint.artifacts[0].version").isNumber())
                .andExpect(jsonPath("$.pendingCheckpoint.artifacts[0].sha256", matchesPattern(HEX64)))
                .andExpect(jsonPath("$.pendingCheckpoint.artifacts[0].content").isMap())
                .andExpect(jsonPath("$.pendingCheckpoint.questions").isEmpty())
                .andExpect(jsonPath("$.pendingCheckpoints.length()").value(1))
                .andExpect(jsonPath("$.pullRequestUrl").isString());

        mvc.perform(get("/api/v1/runs/" + id + "/audit"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].seq").value(1))
                .andExpect(jsonPath("$[0].occurredAt").isString())
                .andExpect(jsonPath("$[0].actor").value("human:alice"))
                .andExpect(jsonPath("$[0].type").value("RUN_CREATED"))
                .andExpect(jsonPath("$[0].payload.workflow").value("sdlc"))
                .andExpect(jsonPath("$[0].hash", matchesPattern(HEX64)))
                .andExpect(jsonPath("$[?(@.type=='ATTEMPT_STARTED')].stageId", hasItem("intake")))
                .andExpect(jsonPath("$[?(@.type=='ATTEMPT_STARTED')].generation", hasItem(1)))
                .andExpect(jsonPath("$[?(@.type=='ATTEMPT_STARTED')].attempt", hasItem(1)));

        mvc.perform(get("/api/v1/runs/" + id + "/audit/verify"))
                .andExpect(jsonPath("$.valid").value(true))
                .andExpect(jsonPath("$.events").isNumber())
                .andExpect(jsonPath("$.headHash", matchesPattern(HEX64)))
                .andExpect(jsonPath("$.firstInvalidSeq").value(nullValue()));

        // the dashboard approves with {comment} only; the actor comes from X-Actor
        postJson("/api/v1/runs/" + id + "/stages/final-approval/approve", "bob", "{\"comment\":\"ship it\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("SUCCEEDED"))
                .andExpect(jsonPath("$.pendingCheckpoint").value(nullValue()));
        assertThat(actorsOf(id, "APPROVED")).isEqualTo("human:bob");
        assertThat(jdbc.sql("select actor from human_action where run_id = ? and action = 'APPROVE'").param(id)
                .query(String.class).single()).isEqualTo("human:bob");
    }

    @Test
    void clarificationCheckpointShapeAndAnswersByQuestionId() throws Exception {
        scripts.script("ambiguity-check").askClarification("Should expired links return 404 or 410?", "Default TTL?");
        UUID id = startViaApi("Links should be able to expire", "alice");
        settleTo(id, RunState.AWAITING_CLARIFICATION);

        mvc.perform(get("/api/v1/runs/" + id))
                .andExpect(jsonPath("$.state").value("AWAITING_CLARIFICATION"))
                .andExpect(jsonPath("$.pendingCheckpoint.type").value("CLARIFICATION"))
                .andExpect(jsonPath("$.pendingCheckpoint.stageId").value("ambiguity-check"))
                .andExpect(jsonPath("$.pendingCheckpoint.questions[0].id").value("q1"))
                .andExpect(jsonPath("$.pendingCheckpoint.questions[0].text").value("Should expired links return 404 or 410?"))
                .andExpect(jsonPath("$.pendingCheckpoint.questions[1].id").value("q2"));

        postJson("/api/v1/runs/" + id + "/clarifications", "dave", "{\"answers\":{\"q1\":\"410\",\"q2\":\"30 days\"}}")
                .andExpect(status().isOk());
        settleTo(id, RunState.AWAITING_APPROVAL);
        JsonNode clarifications = artifacts.latest(id, "clarifications").orElseThrow().content();
        assertThat(clarifications.path("answers").path("q2").asText()).isEqualTo("30 days");
        assertThat(artifacts.latest(id, "clarifications").orElseThrow().actor()).isEqualTo("human:dave");
        mvc.perform(get("/api/v1/runs/" + id))
                .andExpect(jsonPath("$.stages[?(@.stageId=='ambiguity-check')].generation", hasItem(2)))
                .andExpect(jsonPath("$.stages[?(@.stageId=='ambiguity-check' && @.generation==1)].state", hasItem("INVALIDATED")));
    }

    @Test
    void rejectAndStopTakeTheActorFromTheHeader() throws Exception {
        UUID id = startViaApi("Links should be able to expire", "alice");
        settleTo(id, RunState.AWAITING_APPROVAL);
        postJson("/api/v1/runs/" + id + "/stages/final-approval/reject", "erin",
                "{\"feedback\":\"cover the 410 case\",\"mode\":\"replan\"}").andExpect(status().isOk());
        assertThat(actorsOf(id, "REJECTED")).isEqualTo("human:erin");
        settleTo(id, RunState.AWAITING_APPROVAL);

        mvc.perform(post("/api/v1/runs/" + id + "/stop").header("X-Actor", "frank")) // the dashboard sends no body
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("HALTED"))
                .andExpect(jsonPath("$.stateReason").value("stopped by human:frank"));
        assertThat(jdbc.sql("select actor from human_action where run_id = ? and action = 'STOP'").param(id)
                .query(String.class).single()).isEqualTo("human:frank");
    }

    @Test
    void errorsAreProblemDetails() throws Exception {
        mvc.perform(get("/api/v1/runs/" + UUID.randomUUID()))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.title").value("Not found"))
                .andExpect(jsonPath("$.detail").isString())
                .andExpect(jsonPath("$.instance").isString());
        postJson("/api/v1/runs", null, "{\"requirement\":\"  \"}")
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        UUID id = startViaApi("Links should be able to expire", "alice");
        settleTo(id, RunState.AWAITING_APPROVAL);
        postJson("/api/v1/runs/" + id + "/stages/design/approve", "bob", "{}")
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.detail", matchesPattern(".*design.*not awaiting.*")));
        postJson("/api/v1/runs/" + id + "/stages/final-approval/approve", "bob", "{\"generation\":7}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail", matchesPattern("stale approval.*")));
        postJson("/api/v1/runs/" + id + "/clarifications", "bob", "{\"answers\":{\"q1\":\"x\"}}")
                .andExpect(status().isConflict());
        postJson("/api/v1/runs/" + id + "/stages/nope/approve", "bob", "{}").andExpect(status().isNotFound());

        postJson("/api/v1/kill-switch", "ops", "{\"engaged\":true}").andExpect(jsonPath("$.engaged").value(true));
        postJson("/api/v1/runs", "alice", "{\"requirement\":\"x\"}")
                .andExpect(status().isServiceUnavailable())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
        postJson("/api/v1/kill-switch", "ops", "{\"engaged\":false}").andExpect(jsonPath("$.engaged").value(false));
    }

    @Test
    void metricsSummarySupportsSince() throws Exception {
        UUID id = startViaApi("Links should be able to expire", "alice");
        settleTo(id, RunState.AWAITING_APPROVAL);
        approve(id, "final-approval");
        settleTo(id, RunState.SUCCEEDED);
        for (String since : new String[] {"24h", "7d", "30d", "90d"}) {
            mvc.perform(get("/api/v1/metrics/summary").param("since", since))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.since").value(since))
                    .andExpect(jsonPath("$.successRate").isNumber())
                    .andExpect(jsonPath("$.retriesPerRun").isNumber())
                    .andExpect(jsonPath("$.fallbacksPerRun").isNumber())
                    .andExpect(jsonPath("$.replansPerRun").isNumber())
                    .andExpect(jsonPath("$.rollbackFrequency").isNumber())
                    .andExpect(jsonPath("$.totalCompensations").isNumber())
                    .andExpect(jsonPath("$.mttr").isMap())
                    .andExpect(jsonPath("$.unrecoveredFailures").isNumber())
                    .andExpect(jsonPath("$.endToEndLatency.withHumanWait.p50Ms").isNumber())
                    .andExpect(jsonPath("$.endToEndLatency.withoutHumanWait.p95Ms").isNumber())
                    .andExpect(jsonPath("$.stageLatency.intake.p50Ms").isNumber())
                    .andExpect(jsonPath("$.runsByOutcome.succeeded").isNumber());
        }
        mvc.perform(get("/api/v1/metrics/summary").param("since", "yesterday-ish"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
    }

    @Test
    void openApiReportAndDashboardAreServed() throws Exception {
        mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['/api/v1/runs'].get").value(notNullValue()))
                .andExpect(jsonPath("$.paths['/api/v1/runs'].post").value(notNullValue()))
                .andExpect(jsonPath("$.paths['/api/v1/runs/{runId}/stages/{stageId}/approve'].post").value(notNullValue()))
                .andExpect(jsonPath("$.paths['/api/v1/metrics/summary'].get").value(notNullValue()));
        UUID id = startViaApi("Links should be able to expire", "alice");
        settleTo(id, RunState.AWAITING_APPROVAL);
        String report = mvc.perform(get("/api/v1/runs/" + id + "/report"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(report).contains("# Run " + id, "```mermaid", "classDef AWAITING_APPROVAL", "## Decisions and lineage");
        mvc.perform(get("/")).andExpect(status().isOk());
    }
}
