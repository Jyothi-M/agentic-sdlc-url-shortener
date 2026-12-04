package com.jyothi.orchestrator.agent;

import java.util.List;
import java.util.UUID;

/** The last guardrail check before a branch leaves the machine. Implemented by {@code policy}. */
public interface PrePushCheck {

    /** Violations (rule and location only, never matched values) of the change {@code baseRef..ref}. */
    List<String> violations(UUID runId, String baseRef, String ref);
}
