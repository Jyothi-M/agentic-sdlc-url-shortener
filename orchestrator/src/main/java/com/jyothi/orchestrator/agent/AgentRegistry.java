package com.jyothi.orchestrator.agent;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/** All {@link Agent} and {@link AfterAction} beans, by name. Duplicate names fail startup. */
@Component
public class AgentRegistry {

    private final Map<String, Agent> agents;
    private final Map<String, AfterAction> afterActions;

    public AgentRegistry(List<Agent> agents, List<AfterAction> afterActions) {
        this.agents = agents.stream().collect(Collectors.toMap(Agent::name, Function.identity()));
        this.afterActions = afterActions.stream().collect(Collectors.toMap(AfterAction::name, Function.identity()));
    }

    public Optional<Agent> agent(String name) {
        return Optional.ofNullable(agents.get(name));
    }

    public Optional<AfterAction> afterAction(String name) {
        return Optional.ofNullable(afterActions.get(name));
    }

    public Set<String> agentNames() {
        return new TreeSet<>(agents.keySet());
    }

    public Set<String> afterActionNames() {
        return new TreeSet<>(afterActions.keySet());
    }

    /** Agents that cost a model call (counted against {@code max-agent-calls}); built-ins don't. */
    public static boolean isModelAgent(String name) {
        return name != null && !name.startsWith("builtin:") && !"none".equals(name);
    }
}
