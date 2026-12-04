package com.jyothi.orchestrator.agent;

/** Model usage of one agent call, for audit and metrics. No prompt text: only its hash. */
public record Usage(String model, long inputTokens, long outputTokens, String promptSha256) {

    public static final Usage NONE = new Usage(null, 0, 0, null);
}
