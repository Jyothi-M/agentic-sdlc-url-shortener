package com.jyothi.orchestrator.agent;

/**
 * Executes one attempt of a stage. Implementations must honour cancellation: when the worker thread is
 * interrupted (stop, re-plan, timeout) they stop promptly, killing any child process tree, and throw
 * {@link InterruptedException}. Real agents run headless Claude Code ({@code claude -p}); tests use FakeAgent.
 */
public interface Agent {

    /** The name stages refer to in {@code sdlc.yml} ({@code agent:} / {@code fallbackAgent:}). */
    String name();

    AgentResult execute(StageContext context) throws InterruptedException;
}
