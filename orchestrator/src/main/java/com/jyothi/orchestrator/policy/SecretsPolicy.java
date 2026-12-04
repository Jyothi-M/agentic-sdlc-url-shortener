package com.jyothi.orchestrator.policy;

import com.jyothi.orchestrator.gate.Finding;
import com.jyothi.orchestrator.workspace.AddedLine;
import com.jyothi.orchestrator.workspace.ChangeType;
import com.jyothi.orchestrator.workspace.FileChange;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * No secrets in added lines, and no added {@code .env} files. Findings name the rule and {@code path:line}
 * only: the matched value is never stored, logged or audited.
 */
public class SecretsPolicy implements Policy {

    static final Map<String, Pattern> PATTERNS = new LinkedHashMap<>();

    static {
        PATTERNS.put("private-key", Pattern.compile("-----BEGIN [A-Z ]*PRIVATE KEY-----"));
        PATTERNS.put("aws-access-key", Pattern.compile("\\b(?:AKIA|ASIA)[0-9A-Z]{16}\\b"));
        PATTERNS.put("github-token", Pattern.compile("\\b(?:gh[pousr]_[A-Za-z0-9]{36,}|github_pat_[A-Za-z0-9_]{22,})"));
        PATTERNS.put("anthropic-key", Pattern.compile("\\bsk-ant-[A-Za-z0-9_-]{20,}"));
    }

    private static final Pattern ASSIGNMENT = Pattern.compile(
            "(?i)(?:password|passwd|secret|token|api[_-]?key)[\"']?\\s*[:=]\\s*"
                    + "(?:\"([^\"]{8,})\"|'([^']{8,})'|([^\\s\"'#;,]{8,}))"); // quoted values may contain '#' 
    private static final double MIN_ENTROPY = 3.5;

    @Override
    public String name() {
        return "no-secrets";
    }

    @Override
    public boolean hard() {
        return true;
    }

    @Override
    public List<Finding> evaluate(PolicyInput input) {
        List<Finding> findings = new ArrayList<>();
        for (FileChange change : input.diff().changes()) {
            String file = change.path().substring(change.path().lastIndexOf('/') + 1);
            boolean added = change.type() == ChangeType.ADDED || change.type() == ChangeType.RENAMED;
            if (added && (file.equals(".env") || file.startsWith(".env.")) && !file.equals(".env.example")) {
                findings.add(new Finding(name(), change.path(), "added .env file"));
            }
            for (AddedLine line : change.addedLines()) {
                // at most one finding per line: the first matching rule names it
                String rule = PATTERNS.entrySet().stream().filter(e -> e.getValue().matcher(line.text()).find())
                        .map(e -> "matches " + e.getKey()).findFirst().orElse(null);
                Matcher m = ASSIGNMENT.matcher(line.text());
                while (rule == null && m.find()) {
                    String value = m.group(1) != null ? m.group(1) : m.group(2) != null ? m.group(2) : m.group(3);
                    if (!value.startsWith("${") && entropy(value) >= MIN_ENTROPY) {
                        rule = "high-entropy credential assignment";
                    }
                }
                if (rule != null) {
                    findings.add(new Finding(name(), change.path() + ":" + line.number(), rule));
                }
            }
        }
        return findings;
    }

    /** Shannon entropy in bits per character. */
    static double entropy(String s) {
        Map<Character, Integer> counts = new HashMap<>();
        for (char c : s.toCharArray()) {
            counts.merge(c, 1, Integer::sum);
        }
        double h = 0;
        for (int n : counts.values()) {
            double p = (double) n / s.length();
            h -= p * (Math.log(p) / Math.log(2));
        }
        return h;
    }
}
