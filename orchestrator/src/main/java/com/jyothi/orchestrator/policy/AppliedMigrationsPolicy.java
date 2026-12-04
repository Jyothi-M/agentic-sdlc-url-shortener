package com.jyothi.orchestrator.policy;

import com.jyothi.orchestrator.gate.Finding;
import com.jyothi.orchestrator.workspace.ChangeType;
import com.jyothi.orchestrator.workspace.FileChange;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Flyway migrations that exist at the baseline are never modified, deleted or renamed. New migrations must be
 * {@code V<n>__*.sql} with {@code n} above the highest baseline version.
 */
public class AppliedMigrationsPolicy implements Policy {

    private static final Pattern VERSIONED = Pattern.compile("V(\\d+)__.+\\.sql");

    @Override
    public String name() {
        return "no-applied-migration-edits";
    }

    @Override
    public boolean hard() {
        return true;
    }

    @Override
    public List<Finding> evaluate(PolicyInput input) {
        String dir = input.migrationDir().endsWith("/") ? input.migrationDir() : input.migrationDir() + "/";
        Set<String> applied = new HashSet<>(input.baseMigrations());
        int highest = input.baseMigrations().stream().mapToInt(AppliedMigrationsPolicy::version).max().orElse(0);
        List<Finding> findings = new ArrayList<>();
        for (FileChange change : input.diff().changes()) {
            if (change.type() == ChangeType.RENAMED && applied.contains(change.oldPath())) {
                findings.add(new Finding(name(), change.oldPath(), "applied migration renamed"));
            } else if ((change.type() == ChangeType.MODIFIED || change.type() == ChangeType.DELETED)
                    && applied.contains(change.path())) {
                findings.add(new Finding(name(), change.path(), "applied migration " + change.type().name().toLowerCase()));
            }
            boolean newFile = change.type() == ChangeType.ADDED || change.type() == ChangeType.RENAMED;
            if (newFile && change.path().startsWith(dir) && !applied.contains(change.path())) {
                String file = change.path().substring(change.path().lastIndexOf('/') + 1);
                int v = version(change.path());
                if (v < 0) {
                    findings.add(new Finding(name(), change.path(), "new migration " + file + " is not named V<n>__*.sql"));
                } else if (v <= highest) {
                    findings.add(new Finding(name(), change.path(), "new migration version " + v
                            + " must be greater than the highest applied version " + highest));
                }
            }
        }
        return findings;
    }

    static int version(String path) {
        Matcher m = VERSIONED.matcher(path.substring(path.lastIndexOf('/') + 1));
        return m.matches() ? Integer.parseInt(m.group(1)) : -1;
    }
}
