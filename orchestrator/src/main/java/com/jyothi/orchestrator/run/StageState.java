package com.jyothi.orchestrator.run;

public enum StageState {
    PENDING, READY, RUNNING, AWAITING_APPROVAL, SUCCEEDED, FAILED, SKIPPED, INVALIDATED, ROLLED_BACK;

    /** Satisfies a dependency. */
    public boolean done() {
        return this == SUCCEEDED || this == SKIPPED;
    }
}
