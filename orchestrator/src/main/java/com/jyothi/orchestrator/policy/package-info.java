/**
 * Policy guardrails, implemented as gates: only {@code service/**} may change, applied Flyway
 * migrations are never edited, no secrets in diffs, maximum diff size, new dependencies need approval.
 * Hard violations are not retried. Also provides {@code builtin:policy-scan} and the pre-push check (implementations of
 * {@code agent} interfaces). Depends on {@code gate}, {@code agent}, {@code artifact}, {@code workspace}, {@code common}.
 */
package com.jyothi.orchestrator.policy;
