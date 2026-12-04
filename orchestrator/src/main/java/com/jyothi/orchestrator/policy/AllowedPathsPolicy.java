package com.jyothi.orchestrator.policy;

import com.jyothi.orchestrator.common.Glob;
import com.jyothi.orchestrator.gate.Finding;
import com.jyothi.orchestrator.workspace.FileChange;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Only {@code app.target.allowed-paths} ({@code service/**}) may change: both sides of renames, and symlink targets. */
public class AllowedPathsPolicy implements Policy {

    @Override
    public String name() {
        return "allowed-paths";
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
                if (!Glob.matchesAny(input.allowedPaths(), path)) {
                    findings.add(new Finding(name(), path, "path is outside " + input.allowedPaths()));
                }
            }
            if (change.symlinkTarget() != null) {
                String resolved = resolve(change.path(), change.symlinkTarget());
                if (resolved == null || !Glob.matchesAny(input.allowedPaths(), resolved)) {
                    findings.add(new Finding(name(), change.path(), "symlink points outside " + input.allowedPaths()));
                }
            }
        }
        return findings;
    }

    /** Resolves a symlink target relative to the link's directory; null if absolute or escaping the repository. */
    static String resolve(String linkPath, String target) {
        if (target.startsWith("/")) {
            return null;
        }
        Path parent = Path.of(linkPath).getParent();
        Path resolved = (parent == null ? Path.of(target) : parent.resolve(target)).normalize();
        String s = resolved.toString().replace('\\', '/');
        return s.startsWith("..") ? null : s;
    }
}
