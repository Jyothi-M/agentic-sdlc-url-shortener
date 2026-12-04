package com.jyothi.orchestrator.run;

import java.util.Set;

public enum RunState {
    CREATED, RUNNING, AWAITING_APPROVAL, AWAITING_CLARIFICATION, SUCCEEDED, FAILED, HALTED, ROLLED_BACK;

    public boolean terminal() {
        return Set.of(SUCCEEDED, FAILED, HALTED, ROLLED_BACK).contains(this);
    }

    public boolean awaitingHuman() {
        return this == AWAITING_APPROVAL || this == AWAITING_CLARIFICATION;
    }
}
