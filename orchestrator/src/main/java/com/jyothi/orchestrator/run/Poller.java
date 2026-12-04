package com.jyothi.orchestrator.run;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Drives time-based work (backoff expiry, timeouts, wall-time budget, unfinished rollbacks) by calling
 * {@link RunEngine#tick()}. Tests disable it ({@code app.scheduler.polling-enabled=false}) and tick by hand after
 * advancing the clock, so they never sleep.
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "app.scheduler.polling-enabled", havingValue = "true", matchIfMissing = true)
class Poller {

    private final RunEngine engine;

    Poller(RunEngine engine) {
        this.engine = engine;
    }

    @Scheduled(fixedDelayString = "${app.scheduler.poll-interval-ms:1000}")
    void poll() {
        engine.tick();
    }
}
