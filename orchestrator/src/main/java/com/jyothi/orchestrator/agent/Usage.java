package com.jyothi.orchestrator.agent;

/**
 * Model usage of one agent call, for audit and metrics. No prompt text: only its hash.
 *
 * @param costUsd    reported cost of the call ({@code total_cost_usd} of {@code claude -p --output-format json}), or null
 * @param durationMs wall time of the agent process, or 0
 * @param numTurns   agentic turns the call took, or 0
 */
public record Usage(String model, long inputTokens, long outputTokens, String promptSha256, Double costUsd,
                    long durationMs, int numTurns) {

    public static final Usage NONE = new Usage(null, 0, 0, null);

    public Usage(String model, long inputTokens, long outputTokens, String promptSha256) {
        this(model, inputTokens, outputTokens, promptSha256, null, 0, 0);
    }
}
