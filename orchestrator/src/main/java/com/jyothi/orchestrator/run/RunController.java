package com.jyothi.orchestrator.run;

import com.jyothi.orchestrator.common.Actors;
import com.jyothi.orchestrator.common.ApiErrors.BadRequestException;
import com.jyothi.orchestrator.run.RunViews.RunSummary;
import com.jyothi.orchestrator.run.RunViews.RunView;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.net.URI;
import java.time.Duration;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Runs", description = "Start and inspect runs; global kill switch")
class RunController {

    private final RunEngine engine;
    private final RunQueries queries;

    RunController(RunEngine engine, RunQueries queries) {
        this.engine = engine;
        this.queries = queries;
    }

    /**
     * @param budgets optional per-run limits; they can only lower the configured ones ({@code maxWallTime} is ISO-8601)
     */
    record CreateRunRequest(@NotBlank String requirement, BudgetOverrides budgets) {}

    record BudgetOverrides(String maxWallTime, Integer maxAgentCalls, Integer maxRetries, Integer maxReplans) {
        RunBudgets toBudgets() {
            try {
                return new RunBudgets(maxWallTime == null ? null : Duration.parse(maxWallTime),
                        maxAgentCalls == null ? 0 : maxAgentCalls, maxRetries == null ? -1 : maxRetries,
                        maxReplans == null ? -1 : maxReplans);
            } catch (DateTimeParseException e) {
                throw new BadRequestException("budgets.maxWallTime must be an ISO-8601 duration such as PT30M");
            }
        }
    }

    record KillSwitchRequest(boolean engaged) {}

    @GetMapping("/runs")
    @Operation(summary = "List runs, newest first")
    List<RunSummary> list() {
        return queries.list();
    }

    @PostMapping("/runs")
    @Operation(summary = "Start a run (503 while the kill switch is engaged)")
    ResponseEntity<RunView> create(@Valid @RequestBody CreateRunRequest request,
                                   @RequestHeader(value = Actors.HEADER, required = false) String actor) {
        UUID id = engine.createRun(request.requirement(), Actors.human(actor),
                request.budgets() == null ? null : request.budgets().toBudgets());
        return ResponseEntity.created(URI.create("/api/v1/runs/" + id)).body(queries.view(id));
    }

    @GetMapping("/runs/{runId}")
    @Operation(summary = "Run state, every stage generation with its attempts, pending checkpoint, budgets used")
    RunView get(@PathVariable UUID runId) {
        return queries.view(runId);
    }

    @GetMapping("/kill-switch")
    @Operation(summary = "Whether the global kill switch is engaged")
    Map<String, Boolean> killSwitch() {
        return Map.of("engaged", engine.killSwitchEngaged());
    }

    @PostMapping("/kill-switch")
    @Operation(summary = "Engage (halts every live run and refuses new ones) or release the kill switch")
    Map<String, Boolean> setKillSwitch(@RequestBody KillSwitchRequest request,
                                       @RequestHeader(value = Actors.HEADER, required = false) String actor) {
        engine.setKillSwitch(request.engaged(), Actors.human(actor));
        return Map.of("engaged", engine.killSwitchEngaged());
    }
}
