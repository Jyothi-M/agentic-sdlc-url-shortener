package com.jyothi.orchestrator.workflow;

/** {@code requiresApproval} of a stage. */
public enum ApprovalMode {
    ALWAYS("always"), WHEN_HIGH_IMPACT("when-high-impact"), NEVER("never");

    private final String yaml;

    ApprovalMode(String yaml) {
        this.yaml = yaml;
    }

    public static ApprovalMode parse(String value) {
        for (ApprovalMode mode : values()) {
            if (mode.yaml.equals(value)) {
                return mode;
            }
        }
        throw new InvalidWorkflowException("requiresApproval must be always | when-high-impact | never, got: " + value);
    }

    @Override
    public String toString() {
        return yaml;
    }
}
