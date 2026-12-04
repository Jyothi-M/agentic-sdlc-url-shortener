/**
 * The engine: runs and stage executions, their state machines, the scheduler (READY stages on a
 * bounded executor, joins wait for all dependencies), retries, fallback, rollback, safe-stop, re-planning
 * (invalidation of downstream stages). State is persisted after every transition, so runs are resumable.
 * Depends on {@code workflow}, {@code agent}, {@code gate}, {@code artifact}, {@code workspace},
 * {@code audit}, {@code common}. Publishes Spring events for {@code metrics} and {@code report}; never
 * depends on them or on {@code approval}.
 */
package com.jyothi.orchestrator.run;
