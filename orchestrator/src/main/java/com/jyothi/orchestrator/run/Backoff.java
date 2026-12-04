package com.jyothi.orchestrator.run;

import com.jyothi.orchestrator.workflow.RetryPolicy;
import java.time.Duration;

/** Exponential backoff with jitter: {@code min(max, initial × multiplier^(n-1)) × (1 + jitter × sample)}. */
public final class Backoff {

    private Backoff() {}

    /**
     * @param failedAttempts attempts so far (≥ 1); the first retry waits {@code initial}
     * @param jitterFraction e.g. 0.2 adds up to 20%; 0 is deterministic
     * @param sample         uniform random in [0, 1)
     */
    public static Duration delay(RetryPolicy policy, int failedAttempts, double jitterFraction, double sample) {
        double base = policy.initialBackoff().toMillis() * Math.pow(policy.multiplier(), Math.max(0, failedAttempts - 1));
        double capped = Math.min(base, policy.maxBackoff().toMillis());
        return Duration.ofMillis(Math.round(capped * (1 + jitterFraction * sample)));
    }
}
