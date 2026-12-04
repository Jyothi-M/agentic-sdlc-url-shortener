package com.jyothi.orchestrator.workflow;

import java.time.Duration;
import java.util.List;

/**
 * One stage of the workflow, with defaults already merged in. See the field reference at the top of
 * {@code workflows/sdlc.yml}.
 *
 * @param agent            an Agent name, {@code builtin:*}, or {@link #NO_AGENT} for pure human checkpoints
 * @param replanFrom       {@code onFailure.replanFrom}: upstream stage a failure report is fed back to, or null
 * @param feedbackArtifact artifact key a "reject with feedback" is stored under
 * @param afterAgent       built-in action run after the agent succeeds (e.g. {@code builtin:open-draft-pr}), or null
 */
public record StageDefinition(
        String id,
        List<String> dependsOn,
        String agent,
        String fallbackAgent,
        List<String> entryGates,
        List<String> exitGates,
        RetryPolicy retry,
        ApprovalMode requiresApproval,
        Duration timeout,
        String rollback,
        String reworkTarget,
        List<String> writeScope,
        String replanFrom,
        String feedbackArtifact,
        String afterAgent) {

    public static final String NO_AGENT = "none";
    public static final String NO_ROLLBACK = "none";

    public boolean hasAgent() {
        return !NO_AGENT.equals(agent);
    }

    public boolean writes() {
        return !writeScope.isEmpty();
    }

    public boolean hasRollback() {
        return !NO_ROLLBACK.equals(rollback);
    }

    /** Key of the change-set artifact a writing stage produces. */
    public String changeSetKey() {
        return id + "-change-set";
    }
}
