package com.jyothi.orchestrator.run;

import static com.jyothi.orchestrator.run.RunState.AWAITING_APPROVAL;
import static com.jyothi.orchestrator.run.RunState.AWAITING_CLARIFICATION;
import static com.jyothi.orchestrator.run.RunState.CREATED;
import static com.jyothi.orchestrator.run.RunState.HALTED;
import static com.jyothi.orchestrator.run.RunState.RUNNING;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/** The run and stage state machines (docs/ARCHITECTURE.md §4) as explicit tables. Anything else throws. */
public final class Transitions {

    private static final Map<RunState, Set<RunState>> RUN = new EnumMap<>(RunState.class);
    private static final Map<StageState, Set<StageState>> STAGE = new EnumMap<>(StageState.class);

    static {
        RUN.put(CREATED, EnumSet.of(RUNNING, HALTED));
        RUN.put(RUNNING, EnumSet.of(AWAITING_APPROVAL, AWAITING_CLARIFICATION, RunState.SUCCEEDED, RunState.FAILED,
                HALTED, RunState.ROLLED_BACK));
        // the AWAITING_* states are derived; they can swap when one checkpoint closes as another is open
        RUN.put(AWAITING_APPROVAL, EnumSet.of(RUNNING, AWAITING_CLARIFICATION, HALTED, RunState.ROLLED_BACK));
        RUN.put(AWAITING_CLARIFICATION, EnumSet.of(RUNNING, AWAITING_APPROVAL, HALTED));
        for (RunState terminal : EnumSet.of(RunState.SUCCEEDED, RunState.FAILED, HALTED, RunState.ROLLED_BACK)) {
            RUN.put(terminal, EnumSet.noneOf(RunState.class));
        }

        STAGE.put(StageState.PENDING, EnumSet.of(StageState.READY, StageState.SKIPPED, StageState.INVALIDATED));
        // READY -> FAILED: the run terminated while the stage waited for a retry
        STAGE.put(StageState.READY, EnumSet.of(StageState.RUNNING, StageState.INVALIDATED, StageState.FAILED));
        STAGE.put(StageState.RUNNING, EnumSet.of(StageState.READY, StageState.SUCCEEDED, StageState.AWAITING_APPROVAL,
                StageState.FAILED, StageState.INVALIDATED));
        STAGE.put(StageState.AWAITING_APPROVAL, EnumSet.of(StageState.SUCCEEDED, StageState.FAILED, StageState.INVALIDATED));
        STAGE.put(StageState.SUCCEEDED, EnumSet.of(StageState.INVALIDATED, StageState.ROLLED_BACK));
        STAGE.put(StageState.FAILED, EnumSet.of(StageState.ROLLED_BACK));
        // SKIPPED -> INVALIDATED: a re-plan from above an auto-skipped checkpoint re-evaluates it
        STAGE.put(StageState.SKIPPED, EnumSet.of(StageState.INVALIDATED));
        STAGE.put(StageState.INVALIDATED, EnumSet.noneOf(StageState.class));
        STAGE.put(StageState.ROLLED_BACK, EnumSet.noneOf(StageState.class));
    }

    private Transitions() {}

    public static boolean allowed(RunState from, RunState to) {
        return RUN.get(from).contains(to);
    }

    public static boolean allowed(StageState from, StageState to) {
        return STAGE.get(from).contains(to);
    }

    public static void check(RunState from, RunState to) {
        if (!allowed(from, to)) {
            throw new IllegalTransitionException("run", from, to);
        }
    }

    public static void check(StageState from, StageState to) {
        if (!allowed(from, to)) {
            throw new IllegalTransitionException("stage", from, to);
        }
    }
}
