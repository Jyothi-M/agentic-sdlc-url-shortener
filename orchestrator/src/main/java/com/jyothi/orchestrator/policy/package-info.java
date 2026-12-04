/**
 * Policy guardrails, implemented as gates: only {@code service/**} may change, applied Flyway
 * migrations are never edited, no secrets in diffs, maximum diff size, new dependencies need approval.
 * Hard violations are not retried. Depends on {@code gate}, {@code workspace}, {@code common}.
 */
package com.jyothi.orchestrator.policy;
