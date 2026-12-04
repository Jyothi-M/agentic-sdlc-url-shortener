package com.jyothi.orchestrator.common;

/** Actor names recorded on decisions and audit events: {@code system}, {@code human:<name>}, {@code agent:<name>}. */
public final class Actors {

    public static final String SYSTEM = "system";
    /** Header humans identify themselves with; recorded, not verified (no auth in this layer). */
    public static final String HEADER = "X-Actor";

    private Actors() {}

    public static String human(String name) {
        String clean = name == null || name.isBlank() ? "anonymous" : name.strip().replaceAll("[^A-Za-z0-9._@-]", "_");
        return "human:" + clean;
    }

    public static String agent(String name) {
        return "agent:" + name;
    }
}
