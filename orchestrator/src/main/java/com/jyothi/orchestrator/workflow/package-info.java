/**
 * Workflow definition: the SDLC DAG declared in YAML ({@code workflows/sdlc.yml}), loaded and
 * validated at startup (acyclic, unique ids, known dependencies, agents and gates). Immutable at runtime.
 * Depends only on {@code common}.
 */
package com.jyothi.orchestrator.workflow;
