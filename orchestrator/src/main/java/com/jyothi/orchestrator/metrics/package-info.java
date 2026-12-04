/**
 * Micrometer meters and the metrics summary (success rate, retries and rollbacks per run,
 * MTTR, end-to-end and per-stage latency). Listens to engine events and reads persisted runs.
 * Depends on {@code run}, {@code audit}, {@code common}.
 */
package com.jyothi.orchestrator.metrics;
