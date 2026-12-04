package com.jyothi.orchestrator.run;

/** An engine bug: a transition the state tables don't allow. */
public class IllegalTransitionException extends IllegalStateException {
    public IllegalTransitionException(String what, Enum<?> from, Enum<?> to) {
        super("illegal " + what + " transition " + from + " -> " + to);
    }
}
