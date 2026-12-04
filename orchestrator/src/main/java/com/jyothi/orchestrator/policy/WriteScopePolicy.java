package com.jyothi.orchestrator.policy;

import com.jyothi.orchestrator.common.Glob;
import com.jyothi.orchestrator.gate.Finding;
import com.jyothi.orchestrator.workspace.FileChange;
import java.util.ArrayList;
import java.util.List;

/** A stage may only change its own {@code writeScope}, so parallel stages can't collide. */
public class WriteScopePolicy implements Policy {

    @Override
    public String name() {
        return "write-scope";
    }

    @Override
    public boolean hard() {
        return true;
    }

    @Override
    public List<Finding> evaluate(PolicyInput input) {
        List<Finding> findings = new ArrayList<>();
        for (FileChange change : input.diff().changes()) {
            for (String path : change.paths()) {
                if (!Glob.matchesAny(input.writeScope(), path)) {
                    findings.add(new Finding(name(), path, "outside this stage's writeScope " + input.writeScope()));
                }
            }
        }
        return findings;
    }
}
