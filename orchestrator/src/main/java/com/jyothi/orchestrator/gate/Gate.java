package com.jyothi.orchestrator.gate;

/**
 * A named, reusable check. Referenced from {@code sdlc.yml} by name; parameterized gates take an argument after a
 * colon ({@code artifact-present:design-doc}).
 */
public interface Gate {

    String name();

    default boolean parameterized() {
        return false;
    }

    GateResult evaluate(GateContext context, String argument);
}
