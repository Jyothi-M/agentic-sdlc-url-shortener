package com.jyothi.orchestrator.agent;

import com.jyothi.orchestrator.artifact.DecisionType;

/** A decision an agent reports (e.g. {@code DESIGN_CHOICE}); linked to the attempt's inputs and outputs. */
public record ProducedDecision(DecisionType type, String summary, String rationale) {}
