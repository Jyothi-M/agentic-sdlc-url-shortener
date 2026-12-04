package com.jyothi.orchestrator.artifact;

/** Why something happened. Matches the {@code ck_decision_type} constraint. */
public enum DecisionType {
    STAGE_OUTPUT, HIGH_IMPACT_CLASSIFICATION, DESIGN_CHOICE, AUTO_SKIP, APPROVAL, REJECTION, CLARIFICATION,
    RETRY, FALLBACK, REPLAN, ROLLBACK, POLICY_VIOLATION, STOP
}
