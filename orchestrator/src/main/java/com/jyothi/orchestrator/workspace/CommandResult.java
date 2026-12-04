package com.jyothi.orchestrator.workspace;

import java.util.List;

/** Outcome of a build command (compile, {@code mvn verify}). {@code failures} are short, secret-free lines. */
public record CommandResult(boolean success, String summary, List<String> failures) {

    public static CommandResult ok(String summary) {
        return new CommandResult(true, summary, List.of());
    }
}
