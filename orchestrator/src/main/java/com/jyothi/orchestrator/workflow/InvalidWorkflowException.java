package com.jyothi.orchestrator.workflow;

import java.util.List;

/** The workflow definition is malformed or fails validation; the application refuses to start. */
public class InvalidWorkflowException extends RuntimeException {

    private final List<String> errors;

    public InvalidWorkflowException(String error) {
        this(List.of(error));
    }

    public InvalidWorkflowException(List<String> errors) {
        super("Invalid workflow: " + String.join("; ", errors));
        this.errors = List.copyOf(errors);
    }

    public List<String> errors() {
        return errors;
    }
}
