package com.jyothi.orchestrator.agent;

import java.time.Duration;

/** What is left of the run's budgets when the attempt starts. */
public record Budget(int agentCallsLeft, int retriesLeft, int replansLeft, Duration wallTimeLeft) {}
