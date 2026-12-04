package com.jyothi.orchestrator.agent.fake;

import com.jyothi.orchestrator.agent.Feedback;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/** Shared script book and invocation log for all fake agents. Tests script it, then assert on {@link #invocations()}. */
public class FakeAgentScripts {

    /**
     * One call of a fake agent.
     *
     * @param artifacts the artifact versions in the context ({@code key → version})
     */
    public record Invocation(String stageId, String agent, int generation, int attempt, boolean fallback,
                             Map<String, Integer> artifacts, List<Feedback> feedback) {}

    private final Map<String, FakeScript> scripts = new ConcurrentHashMap<>();
    private final List<Invocation> invocations = new CopyOnWriteArrayList<>();
    private final AtomicInteger running = new AtomicInteger();
    private final AtomicInteger maxRunning = new AtomicInteger();

    /** Script for a stage, whichever agent runs it. */
    public FakeScript script(String stageId) {
        return scripts.computeIfAbsent(stageId, k -> new FakeScript());
    }

    /** Script for a stage when run by a specific agent (e.g. only the primary, not the fallback). */
    public FakeScript script(String stageId, String agent) {
        return scripts.computeIfAbsent(stageId + "@" + agent, k -> new FakeScript());
    }

    FakeScript find(String stageId, String agent) {
        FakeScript specific = scripts.get(stageId + "@" + agent);
        return specific != null ? specific : scripts.computeIfAbsent(stageId, k -> new FakeScript());
    }

    public List<Invocation> invocations() {
        return List.copyOf(invocations);
    }

    public List<Invocation> invocations(String stageId) {
        return invocations.stream().filter(i -> i.stageId().equals(stageId)).toList();
    }

    /** Highest number of fake agents that were executing at the same moment. */
    public int maxConcurrent() {
        return maxRunning.get();
    }

    public int running() {
        return running.get();
    }

    /** Releases every blocked agent and forgets all scripts and invocations. */
    public void reset() {
        scripts.values().forEach(FakeScript::release);
        scripts.clear();
        invocations.clear();
        maxRunning.set(0);
    }

    void record(Invocation invocation) {
        invocations.add(invocation);
    }

    void started() {
        int now = running.incrementAndGet();
        maxRunning.accumulateAndGet(now, Math::max);
    }

    void finished() {
        running.decrementAndGet();
    }
}
