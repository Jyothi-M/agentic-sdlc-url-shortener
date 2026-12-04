package com.jyothi.orchestrator.agent.fake;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * How a {@link FakeAgent} behaves for one stage (optionally one agent of that stage). Fluent; every call
 * returns {@code this}. Unscripted stages succeed with sensible default artifacts.
 */
public final class FakeScript {

    final AtomicInteger calls = new AtomicInteger();
    volatile int failTimes;
    volatile boolean alwaysFail;
    volatile boolean retryable = true;
    volatile String failureReason = "scripted failure";
    volatile List<String> questions = List.of();
    final Map<String, JsonNode> artifacts = new LinkedHashMap<>();
    final Set<String> omitted = new LinkedHashSet<>();
    final Set<String> omittedOnce = new LinkedHashSet<>();
    final Map<String, String> files = new LinkedHashMap<>();
    volatile String highImpactReason;
    volatile Duration takes;
    private volatile CountDownLatch release;
    private final CountDownLatch entered = new CountDownLatch(1);

    /** Fail the first {@code n} calls (retryable), then behave normally. */
    public FakeScript failTimes(int n) {
        this.failTimes = n;
        return this;
    }

    public FakeScript alwaysFail() {
        this.alwaysFail = true;
        return this;
    }

    /** Failures are reported as not retryable (skips remaining attempts). */
    public FakeScript nonRetryable() {
        this.retryable = false;
        return this;
    }

    public FakeScript failureReason(String reason) {
        this.failureReason = reason;
        return this;
    }

    /** Return NEEDS_HUMAN with these open questions until a {@code clarifications} artifact exists. */
    public FakeScript askClarification(String... questions) {
        this.questions = List.of(questions);
        return this;
    }

    /** Produce (or override) an artifact. */
    public FakeScript produce(String key, JsonNode content) {
        artifacts.put(key, content);
        return this;
    }

    /** Don't produce a default artifact. */
    public FakeScript omit(String key) {
        omitted.add(key);
        return this;
    }

    /** Don't produce a default artifact on the first call only (an exit gate then fails once). */
    public FakeScript omitOnce(String key) {
        omittedOnce.add(key);
        return this;
    }

    /** Write a file in the attempt's worktree (writing stages only). */
    public FakeScript writeFile(String path, String content) {
        files.put(path, content);
        return this;
    }

    public FakeScript highImpact(String reason) {
        this.highImpactReason = reason;
        return this;
    }

    /** Simulated work time: advances the application clock (meaningful with a fixed clock). */
    public FakeScript takes(Duration duration) {
        this.takes = duration;
        return this;
    }

    /** Block inside the agent until {@link #release()} (or until the worker is interrupted). */
    public FakeScript block() {
        this.release = new CountDownLatch(1);
        return this;
    }

    public void release() {
        CountDownLatch latch = release;
        if (latch != null) {
            latch.countDown();
        }
    }

    /** Waits (real time, bounded) until the agent has been entered at least once. */
    public boolean awaitEntered(long seconds) throws InterruptedException {
        return entered.await(seconds, TimeUnit.SECONDS);
    }

    public int calls() {
        return calls.get();
    }

    void enter() throws InterruptedException {
        entered.countDown();
        CountDownLatch latch = release;
        if (latch != null) {
            latch.await();
        }
    }

    List<String> questionsCopy() {
        return new ArrayList<>(questions);
    }
}
