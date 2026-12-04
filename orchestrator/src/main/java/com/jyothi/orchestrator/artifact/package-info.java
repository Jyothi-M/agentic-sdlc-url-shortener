/**
 * Versioned stage outputs (content-addressed by SHA-256) and decisions with lineage: which
 * input artifact versions led to which outputs. Versions are never overwritten; re-planning adds new ones.
 * Depends only on {@code common}.
 */
package com.jyothi.orchestrator.artifact;
