package com.jyothi.orchestrator.run;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

class TransitionsTest {

    @ParameterizedTest
    @CsvSource({"PENDING,READY", "PENDING,SKIPPED", "READY,RUNNING", "RUNNING,READY", "RUNNING,AWAITING_APPROVAL",
            "AWAITING_APPROVAL,SUCCEEDED", "AWAITING_APPROVAL,INVALIDATED", "SUCCEEDED,INVALIDATED",
            "SUCCEEDED,ROLLED_BACK", "FAILED,ROLLED_BACK", "SKIPPED,INVALIDATED", "READY,FAILED"})
    void allowedStageTransitions(StageState from, StageState to) {
        assertThat(Transitions.allowed(from, to)).isTrue();
    }

    @ParameterizedTest
    @CsvSource({"PENDING,RUNNING", "PENDING,SUCCEEDED", "SUCCEEDED,RUNNING", "FAILED,READY", "INVALIDATED,PENDING",
            "ROLLED_BACK,SUCCEEDED", "SKIPPED,SUCCEEDED", "FAILED,INVALIDATED"})
    void illegalStageTransitionsThrow(StageState from, StageState to) {
        assertThatThrownBy(() -> Transitions.check(from, to)).isInstanceOf(IllegalTransitionException.class)
                .hasMessageContaining(from + " -> " + to);
    }

    @ParameterizedTest
    @CsvSource({"CREATED,RUNNING", "RUNNING,AWAITING_APPROVAL", "AWAITING_APPROVAL,RUNNING", "RUNNING,SUCCEEDED",
            "RUNNING,FAILED", "AWAITING_CLARIFICATION,HALTED", "AWAITING_APPROVAL,ROLLED_BACK", "RUNNING,ROLLED_BACK"})
    void allowedRunTransitions(RunState from, RunState to) {
        assertThat(Transitions.allowed(from, to)).isTrue();
    }

    @ParameterizedTest
    @CsvSource({"CREATED,SUCCEEDED", "AWAITING_APPROVAL,SUCCEEDED", "AWAITING_CLARIFICATION,ROLLED_BACK",
            "AWAITING_APPROVAL,FAILED"})
    void illegalRunTransitions(RunState from, RunState to) {
        assertThat(Transitions.allowed(from, to)).isFalse();
    }

    @ParameterizedTest
    @EnumSource(value = RunState.class, names = {"SUCCEEDED", "FAILED", "HALTED", "ROLLED_BACK"})
    void terminalRunStatesAreFinal(RunState terminal) {
        for (RunState to : RunState.values()) {
            assertThat(Transitions.allowed(terminal, to)).isFalse();
        }
    }

    @Test
    void onlySucceededAndSkippedSatisfyADependency() {
        for (StageState s : StageState.values()) {
            assertThat(s.done()).isEqualTo(s == StageState.SUCCEEDED || s == StageState.SKIPPED);
        }
    }
}
