package com.jyothi.orchestrator.run;

import com.jyothi.orchestrator.common.AppProperties;
import jakarta.annotation.PreDestroy;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The bounded executor shared by all runs ({@code app.scheduler.max-parallel-stages}). The engine takes a permit
 * <em>inside</em> its transaction before moving a stage to RUNNING; with no permit the stage simply stays READY
 * (backpressure). The permit is returned as soon as the agent work ends, before the completion transaction, so the
 * follow-up dispatch can reuse it. {@link #isIdle()} is true only when no attempt is between dispatch and completion.
 */
@org.springframework.stereotype.Component
public class StageScheduler {

    private static final Logger log = LoggerFactory.getLogger(StageScheduler.class);

    private final Semaphore permits;
    private final ExecutorService pool;
    private final AtomicInteger inFlight = new AtomicInteger();
    private final Map<Long, Future<?>> running = new ConcurrentHashMap<>();
    private volatile boolean shuttingDown;

    StageScheduler(AppProperties props) {
        int size = props.scheduler().maxParallelStages();
        this.permits = new Semaphore(size);
        AtomicInteger n = new AtomicInteger();
        this.pool = Executors.newFixedThreadPool(size, r -> {
            Thread t = new Thread(r, "stage-worker-" + n.incrementAndGet());
            t.setDaemon(true);
            return t;
        });
    }

    boolean tryAcquire() {
        if (shuttingDown || !permits.tryAcquire()) {
            return false;
        }
        inFlight.incrementAndGet();
        return true;
    }

    /** Returns a permit taken in a transaction that rolled back. */
    void abandon() {
        permits.release();
        inFlight.decrementAndGet();
    }

    /** Runs {@code work} (the attempt) then {@code complete} (its transaction) on a worker, using an acquired permit. */
    <T> void submit(long attemptId, Supplier<T> work, Consumer<T> complete) {
        FutureTask<Void> task = new FutureTask<>(() -> {
            boolean released = false;
            try {
                T result = work.get();
                Thread.interrupted(); // a late cancel must not leak into the completion transaction
                permits.release();
                released = true;
                if (!shuttingDown) {
                    complete.accept(result);
                }
            } catch (RuntimeException e) {
                if (!shuttingDown) {
                    log.error("attempt {} worker failed", attemptId, e);
                }
            } finally {
                if (!released) {
                    permits.release();
                }
                running.remove(attemptId);
                inFlight.decrementAndGet();
            }
            return null;
        });
        running.put(attemptId, task);
        pool.execute(task);
    }

    /** Interrupts the worker of an attempt (the agent must stop and kill its process tree). */
    void cancel(long attemptId) {
        Future<?> f = running.get(attemptId);
        if (f != null) {
            f.cancel(true);
        }
    }

    public boolean isIdle() {
        return inFlight.get() == 0;
    }

    boolean shuttingDown() {
        return shuttingDown;
    }

    @PreDestroy
    void shutdown() {
        shuttingDown = true;
        pool.shutdownNow();
    }
}
