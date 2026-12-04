package com.jyothi.orchestrator.workspace;

import java.util.UUID;

/** A fresh, isolated working copy for one attempt of one writing stage, at {@code baseRef}. */
public record WorkspaceHandle(String id, UUID runId, String stageId, int generation, int attempt, String baseRef) {}
