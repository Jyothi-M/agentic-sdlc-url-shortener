package com.jyothi.orchestrator.common;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;

/**
 * The only source of time in the application. Instants are truncated to microseconds, the precision of
 * Postgres {@code timestamptz}, so what is hashed or compared in memory equals what is read back.
 * In fixed mode (tests) time only moves when {@link #advance} or {@link #set} is called.
 */
public class AppClock extends Clock {

    private final Clock system = Clock.systemUTC();
    private Instant fixed;
    private Duration offset = Duration.ZERO;

    public AppClock(Instant fixedAt) {
        this.fixed = fixedAt;
    }

    public static AppClock system() {
        return new AppClock(null);
    }

    @Override
    public synchronized Instant instant() {
        Instant now = fixed != null ? fixed : system.instant().plus(offset);
        return now.truncatedTo(ChronoUnit.MICROS);
    }

    public synchronized void advance(Duration duration) {
        if (fixed != null) {
            fixed = fixed.plus(duration);
        } else {
            offset = offset.plus(duration);
        }
    }

    /** Moves time to {@code instant} (never backwards). */
    public synchronized void set(Instant instant) {
        Instant now = instant();
        if (instant.isAfter(now)) {
            advance(Duration.between(now, instant));
        }
    }

    @Override
    public ZoneId getZone() {
        return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
        throw new UnsupportedOperationException("AppClock is always UTC");
    }
}
