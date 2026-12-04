/**
 * Append-only, hash-chained audit log ({@code audit_event}): every transition, gate result,
 * agent call, approval and rollback, each event hashing its predecessor. Exposes chain verification.
 * Depends only on {@code common}.
 */
package com.jyothi.orchestrator.audit;
