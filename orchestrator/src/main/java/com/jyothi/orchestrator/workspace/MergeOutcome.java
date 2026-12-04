package com.jyothi.orchestrator.workspace;

import java.util.List;

/** Result of merging stage commits onto a base: {@code commit} is null when there are conflicts. */
public record MergeOutcome(boolean clean, String commit, List<String> conflicts) {}
