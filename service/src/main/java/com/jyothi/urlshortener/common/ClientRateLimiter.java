package com.jyothi.urlshortener.common;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Ticker;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.ConsumptionProbe;
import io.github.bucket4j.TimeMeter;
import java.time.Duration;

/**
 * Per-client token buckets (Bucket4j), held in memory on this instance only.
 *
 * <p>Buckets live in a Caffeine cache bounded by size and idle time, so a flood of distinct IPs
 * cannot grow memory without limit. A bucket is only dropped after {@code idleExpiry} without
 * requests, which must be at least the refill period: by then the bucket would be full again, so
 * dropping it never gives a client extra requests. Under extreme size pressure the least recently
 * used buckets can be evicted early; that is the accepted cost of the memory bound.
 */
public class ClientRateLimiter {

    /**
     * Outcome of one request.
     *
     * @param allowed           whether the request may proceed
     * @param remaining         tokens left after this request (0 when denied)
     * @param retryAfterSeconds when denied, whole seconds until a token is available (at least 1)
     */
    public record Decision(boolean allowed, long remaining, long retryAfterSeconds) {
    }

    private static final long NANOS_PER_SECOND = 1_000_000_000L;

    private final long capacity;
    private final Duration refillPeriod;
    private final TimeMeter timeMeter;
    private final Cache<String, Bucket> buckets;

    public ClientRateLimiter(RateLimitProperties properties) {
        this(properties.createLinks(), properties.maxTrackedClients(), properties.idleExpiry(),
                TimeMeter.SYSTEM_NANOTIME, Ticker.systemTicker());
    }

    ClientRateLimiter(RateLimitProperties.Limit limit, long maxTrackedClients, Duration idleExpiry,
                      TimeMeter timeMeter, Ticker ticker) {
        if (idleExpiry.compareTo(limit.refillPeriod()) < 0) {
            throw new IllegalArgumentException("app.rate-limit.idle-expiry (" + idleExpiry
                    + ") must be >= refill-period (" + limit.refillPeriod()
                    + "), or idle clients would get a fresh bucket early");
        }
        this.capacity = limit.capacity();
        this.refillPeriod = limit.refillPeriod();
        this.timeMeter = timeMeter;
        this.buckets = Caffeine.newBuilder()
                .maximumSize(maxTrackedClients)
                .expireAfterAccess(idleExpiry)
                .ticker(ticker)
                .build();
    }

    /** Takes one token from {@code clientKey}'s bucket, creating a full bucket on first use. */
    public Decision tryConsume(String clientKey) {
        ConsumptionProbe probe = buckets.get(clientKey, key -> newBucket()).tryConsumeAndReturnRemaining(1);
        if (probe.isConsumed()) {
            return new Decision(true, probe.getRemainingTokens(), 0);
        }
        long seconds = Math.ceilDiv(probe.getNanosToWaitForRefill(), NANOS_PER_SECOND);
        return new Decision(false, 0, Math.max(1, seconds));
    }

    /** Number of clients currently tracked, after pending evictions. For tests and diagnostics. */
    long trackedClients() {
        buckets.cleanUp();
        return buckets.estimatedSize();
    }

    private Bucket newBucket() {
        return Bucket.builder()
                .addLimit(limit -> limit.capacity(capacity).refillGreedy(capacity, refillPeriod))
                .withCustomTimePrecision(timeMeter)
                .build();
    }
}
