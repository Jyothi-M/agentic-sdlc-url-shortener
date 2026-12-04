package com.jyothi.orchestrator.gate;

import java.util.List;

/** @param hard a hard policy violation: the stage fails without retry, fallback or re-plan */
public record GateResult(boolean passed, boolean hard, List<Finding> findings) {

    public GateResult {
        findings = List.copyOf(findings);
    }

    public static GateResult pass() {
        return new GateResult(true, false, List.of());
    }

    public static GateResult fail(String rule, String message) {
        return new GateResult(false, false, List.of(new Finding(rule, null, message)));
    }

    public static GateResult of(List<Finding> findings, boolean hard) {
        return findings.isEmpty() ? pass() : new GateResult(false, hard, findings);
    }
}
