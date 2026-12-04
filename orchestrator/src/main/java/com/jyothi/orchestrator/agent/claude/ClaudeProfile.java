package com.jyothi.orchestrator.agent.claude;

/**
 * Tool restrictions of a Claude Code agent (docs/ARCHITECTURE.md §12). The allow-lists come from
 * {@code app.agents.claude.profiles}; the deny-list applies to every profile and wins over the allow-list.
 * <ul>
 *   <li>{@link #ANALYSIS}: intake, ambiguity-check, impact-analysis, design, release-readiness. Read-only
 *       (Read, Grep, Glob); no edits, no Bash.</li>
 *   <li>{@link #CODE}: implementation, tests, docs. Read, Grep, Glob, Edit, Write and Bash limited to
 *       {@code ./mvnw} in {@code service/}. Never {@code git push}, never {@code gh}.</li>
 *   <li>{@link #CONSERVATIVE}: implementation fallback. Same tools as code; the prompt asks for the smallest
 *       possible diff.</li>
 * </ul>
 */
public enum ClaudeProfile {
    ANALYSIS("analysis", false),
    CODE("code", true),
    CONSERVATIVE("code", true);

    private final String rules;
    private final boolean writes;

    ClaudeProfile(String rules, boolean writes) {
        this.rules = rules;
        this.writes = writes;
    }

    /** Suffix of the {@code prompts/_rules-<rules>.md} appended to every prompt of this profile. */
    String rules() {
        return rules;
    }

    boolean writes() {
        return writes;
    }
}
