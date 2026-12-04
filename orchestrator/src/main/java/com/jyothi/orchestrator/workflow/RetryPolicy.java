package com.jyothi.orchestrator.workflow;

import java.time.Duration;

/** @param maxAttempts attempts with the primary agent, including the first */
public record RetryPolicy(int maxAttempts, Duration initialBackoff, double multiplier, Duration maxBackoff) {}
