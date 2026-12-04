package com.jyothi.orchestrator.gate;

/** A gate or policy finding. Never contains secret values: rule, location and a description only. */
public record Finding(String rule, String location, String message) {

    @Override
    public String toString() {
        return rule + (location == null ? "" : " @ " + location) + ": " + message;
    }
}
