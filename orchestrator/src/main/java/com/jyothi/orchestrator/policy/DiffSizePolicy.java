package com.jyothi.orchestrator.policy;

import com.jyothi.orchestrator.gate.Finding;
import java.util.List;

/** Added + deleted lines ≤ {@code app.policy.max-diff-lines}. Soft: retried with "make it smaller", then fallback. */
public class DiffSizePolicy implements Policy {

    @Override
    public String name() {
        return "max-diff-size";
    }

    @Override
    public boolean hard() {
        return false;
    }

    @Override
    public List<Finding> evaluate(PolicyInput input) {
        int size = input.diff().addedLines() + input.diff().deletedLines();
        return size <= input.maxDiffLines() ? List.of()
                : List.of(new Finding(name(), null, "diff has " + size + " changed lines; the limit is "
                        + input.maxDiffLines() + ". Make the change smaller."));
    }
}
