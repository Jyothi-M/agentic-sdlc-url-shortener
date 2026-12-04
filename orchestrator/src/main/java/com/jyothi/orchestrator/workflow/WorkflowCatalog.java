package com.jyothi.orchestrator.workflow;

import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

/**
 * What a workflow may refer to: registered agents (including {@code builtin:*}), gates, rollback and
 * after-agent actions, and the paths runs may change. Built by the engine from the beans that exist.
 */
public record WorkflowCatalog(
        Set<String> agents,
        Predicate<String> gateExists,
        Set<String> rollbackActions,
        Set<String> afterAgentActions,
        List<String> allowedPaths) {}
