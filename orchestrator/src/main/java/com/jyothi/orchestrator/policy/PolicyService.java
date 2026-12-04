package com.jyothi.orchestrator.policy;

import com.jyothi.orchestrator.common.AppProperties;
import com.jyothi.orchestrator.gate.Finding;
import com.jyothi.orchestrator.workspace.Diff;
import com.jyothi.orchestrator.workspace.Workspace;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Service;

/** The guardrail rules and how to build their input from the workspace. */
@Service
public class PolicyService {

    public static final List<Policy> POLICIES = List.of(new AllowedPathsPolicy(), new WriteScopePolicy(),
            new AppliedMigrationsPolicy(), new SecretsPolicy(), new DiffSizePolicy());

    private final Workspace workspace;
    private final AppProperties props;

    PolicyService(Workspace workspace, AppProperties props) {
        this.workspace = workspace;
        this.props = props;
    }

    /**
     * @param fromRef   base of the change (a commit or the run baseline)
     * @param toRef     head commit
     * @param runBaseRef the run baseline, for applied migrations
     */
    public PolicyInput input(Diff diff, String fromRef, String toRef, String runBaseRef, List<String> writeScope,
                             Set<String> declaredDependencies) {
        return new PolicyInput(diff, writeScope, props.target().allowedPaths(),
                path -> workspace.readFile(fromRef, path),
                path -> toRef == null ? Optional.empty() : workspace.readFile(toRef, path),
                workspace.listFiles(runBaseRef, props.policy().migrationDir()),
                declaredDependencies, props.policy().maxDiffLines(), props.policy().migrationDir(),
                props.policy().pomPath());
    }

    /** Findings of every rule; write-scope only when a scope is given. */
    public List<Finding> evaluate(PolicyInput input, boolean hardOnly) {
        List<Finding> findings = new ArrayList<>();
        for (Policy policy : POLICIES) {
            if ((hardOnly && !policy.hard()) || (policy instanceof WriteScopePolicy && input.writeScope().isEmpty())) {
                continue;
            }
            findings.addAll(policy.evaluate(input));
        }
        return findings;
    }
}
