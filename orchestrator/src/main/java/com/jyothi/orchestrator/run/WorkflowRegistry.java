package com.jyothi.orchestrator.run;

import com.jyothi.orchestrator.agent.AgentRegistry;
import com.jyothi.orchestrator.common.AppClock;
import com.jyothi.orchestrator.common.AppProperties;
import com.jyothi.orchestrator.gate.GateRegistry;
import com.jyothi.orchestrator.workflow.StageDefinition;
import com.jyothi.orchestrator.workflow.WorkflowCatalog;
import com.jyothi.orchestrator.workflow.WorkflowDefinition;
import com.jyothi.orchestrator.workflow.WorkflowParser;
import com.jyothi.orchestrator.workflow.WorkflowValidator;
import com.jyothi.orchestrator.workspace.Workspace;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Loads {@code app.workflow.definition} at startup, validates it against the agents, gates and actions that exist
 * (an invalid workflow stops the application), and stores it so runs can pin it. Runs always read their
 * definition back by id, so editing the YAML never changes a run in flight.
 */
@Component
public class WorkflowRegistry {

    private final WorkflowDefinitionRepository repository;
    private final Map<Long, WorkflowDefinition> pinned = new ConcurrentHashMap<>();
    private final long currentId;

    WorkflowRegistry(ResourceLoader resources, AppProperties props, AgentRegistry agents, GateRegistry gates,
                     WorkflowDefinitionRepository repository, TransactionTemplate tx, AppClock clock) throws IOException {
        this.repository = repository;
        String source;
        try (InputStream in = resources.getResource(props.workflow().definition()).getInputStream()) {
            source = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        WorkflowDefinition definition = WorkflowParser.parse(source);
        Set<String> rollbacks = new HashSet<>(Workspace.COMPENSATIONS);
        rollbacks.add(StageDefinition.NO_ROLLBACK);
        WorkflowValidator.validateOrThrow(definition, new WorkflowCatalog(agents.agentNames(), gates::exists,
                rollbacks, agents.afterActionNames(), props.target().allowedPaths()));
        this.currentId = tx.execute(s -> repository
                .findByNameAndVersionAndSha256(definition.name(), definition.version(), definition.sha256())
                .orElseGet(() -> repository.save(new WorkflowDefinitionRecord(definition.name(), definition.version(),
                        definition.sha256(), source, clock.instant())))
                .id);
        pinned.put(currentId, definition);
    }

    long currentId() {
        return currentId;
    }

    public WorkflowDefinition current() {
        return pinned(currentId);
    }

    public WorkflowDefinition pinned(long id) {
        return pinned.computeIfAbsent(id, key -> WorkflowParser.parse(repository.findById(key)
                .orElseThrow(() -> new IllegalStateException("workflow definition " + key + " missing")).source));
    }
}
