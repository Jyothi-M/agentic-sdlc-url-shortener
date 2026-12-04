package com.jyothi.orchestrator.policy;

import com.jyothi.orchestrator.gate.Finding;
import java.util.List;

/** A guardrail rule over a diff (docs/ARCHITECTURE.md §11). Exposed as the gate {@code policy:<name>}. */
public interface Policy {

    String name();

    /** Hard violations fail the stage without retry; soft ones are retried with the findings as feedback. */
    boolean hard();

    List<Finding> evaluate(PolicyInput input);
}
