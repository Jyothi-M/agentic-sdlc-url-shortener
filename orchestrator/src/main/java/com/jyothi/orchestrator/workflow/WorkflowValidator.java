package com.jyothi.orchestrator.workflow;

import com.jyothi.orchestrator.common.Glob;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Startup validation of a workflow (docs/ARCHITECTURE.md §2). Collects every error rather than stopping at
 * the first, so a broken YAML is fixed in one pass.
 */
public final class WorkflowValidator {

    private WorkflowValidator() {}

    public static void validateOrThrow(WorkflowDefinition workflow, WorkflowCatalog catalog) {
        List<String> errors = validate(workflow, catalog);
        if (!errors.isEmpty()) {
            throw new InvalidWorkflowException(errors);
        }
    }

    public static List<String> validate(WorkflowDefinition workflow, WorkflowCatalog catalog) {
        List<String> errors = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        for (StageDefinition stage : workflow.stages()) {
            if (!ids.add(stage.id())) {
                errors.add("duplicate stage id: " + stage.id());
            }
        }
        for (StageDefinition stage : workflow.stages()) {
            String where = "stage " + stage.id() + ": ";
            for (String dep : stage.dependsOn()) {
                if (!ids.contains(dep)) {
                    errors.add(where + "unknown dependency " + dep);
                }
                if (dep.equals(stage.id())) {
                    errors.add(where + "depends on itself");
                }
            }
            if (stage.hasAgent() && !catalog.agents().contains(stage.agent())) {
                errors.add(where + "unknown agent " + stage.agent());
            }
            if (stage.fallbackAgent() != null && !catalog.agents().contains(stage.fallbackAgent())) {
                errors.add(where + "unknown fallbackAgent " + stage.fallbackAgent());
            }
            for (String gate : concat(stage.entryGates(), stage.exitGates())) {
                if (!catalog.gateExists().test(gate)) {
                    errors.add(where + "unknown gate " + gate);
                }
            }
            if (!catalog.rollbackActions().contains(stage.rollback())) {
                errors.add(where + "unknown rollback action " + stage.rollback());
            }
            if (stage.afterAgent() != null && !catalog.afterAgentActions().contains(stage.afterAgent())) {
                errors.add(where + "unknown afterAgent action " + stage.afterAgent());
            }
            if (stage.retry().maxAttempts() < 1) {
                errors.add(where + "retry.maxAttempts must be at least 1");
            }
            if (stage.retry().multiplier() < 1.0) {
                errors.add(where + "retry.backoff.multiplier must be at least 1.0");
            }
            for (String scope : stage.writeScope()) {
                if (catalog.allowedPaths().stream().noneMatch(allowed -> Glob.contains(allowed, scope))) {
                    errors.add(where + "writeScope " + scope + " is not inside " + catalog.allowedPaths());
                }
            }
            if (!stage.hasAgent() && stage.requiresApproval() == ApprovalMode.NEVER) {
                errors.add(where + "agent none with requiresApproval never does nothing");
            }
        }
        List<String> order = workflow.topologicalOrder();
        if (order.size() != workflow.stages().size()) {
            List<String> cyclic = workflow.ids().stream().filter(id -> !order.contains(id)).toList();
            errors.add("dependency cycle among " + cyclic);
            return errors;
        }
        if (workflow.entries().size() != 1) {
            errors.add("workflow must have exactly one entry stage, found " + workflow.entries());
        }
        for (StageDefinition stage : workflow.stages()) {
            Set<String> ancestors = workflow.ancestors(stage.id());
            if (stage.reworkTarget() != null && !ancestors.contains(stage.reworkTarget())) {
                errors.add("stage " + stage.id() + ": reworkTarget " + stage.reworkTarget() + " must be an ancestor");
            }
            if (stage.replanFrom() != null && !ancestors.contains(stage.replanFrom())) {
                errors.add("stage " + stage.id() + ": onFailure.replanFrom " + stage.replanFrom() + " must be an ancestor");
            }
        }
        return errors;
    }

    private static List<String> concat(List<String> a, List<String> b) {
        List<String> all = new ArrayList<>(a);
        all.addAll(b);
        return all;
    }
}
