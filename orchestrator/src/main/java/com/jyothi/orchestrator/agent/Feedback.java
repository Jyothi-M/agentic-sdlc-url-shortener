package com.jyothi.orchestrator.agent;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Something the next attempt should take into account: gate findings of an earlier attempt, a human
 * rejection, a validation failure report.
 *
 * @param source e.g. {@code attempt 1}, {@code design-feedback v1}
 */
public record Feedback(String source, String summary, JsonNode details) {}
