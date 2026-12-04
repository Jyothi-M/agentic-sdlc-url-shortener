package com.jyothi.urlshortener.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.benmanes.caffeine.cache.Ticker;
import io.github.bucket4j.TimeMeter;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class ClientRateLimiterTest {

    /** One controllable clock for both Bucket4j (refill) and Caffeine (expiry). */
    static final class FakeClock implements TimeMeter, Ticker {
        private long nanos;

        void advance(Duration duration) {
            nanos += duration.toNanos();
        }

        @Override
        public long currentTimeNanos() {
            return nanos;
        }

        @Override
        public boolean isWallClockBased() {
            return false;
        }

        @Override
        public long read() {
            return nanos;
        }
    }

    private final FakeClock clock = new FakeClock();

    private ClientRateLimiter limiter(long capacity, Duration refill, long maxClients, Duration idleExpiry) {
        return new ClientRateLimiter(new RateLimitProperties.Limit(capacity, refill), maxClients, idleExpiry,
                clock, clock);
    }

    @Test
    void allowsUpToCapacityThenDeniesWithRetryAfter() {
        ClientRateLimiter limiter = limiter(3, Duration.ofMinutes(1), 100, Duration.ofMinutes(10));

        assertThat(limiter.tryConsume("a")).isEqualTo(new ClientRateLimiter.Decision(true, 2, 0));
        assertThat(limiter.tryConsume("a")).isEqualTo(new ClientRateLimiter.Decision(true, 1, 0));
        assertThat(limiter.tryConsume("a")).isEqualTo(new ClientRateLimiter.Decision(true, 0, 0));

        // 3 tokens per minute, refilled evenly: the next token is 20 s away.
        assertThat(limiter.tryConsume("a")).isEqualTo(new ClientRateLimiter.Decision(false, 0, 20));
    }

    @Test
    void retryAfterRoundsUpAndIsAtLeastOneSecond() {
        ClientRateLimiter limiter = limiter(3, Duration.ofMinutes(1), 100, Duration.ofMinutes(10));
        for (int i = 0; i < 3; i++) {
            limiter.tryConsume("a");
        }

        clock.advance(Duration.ofMillis(19_500));
        assertThat(limiter.tryConsume("a").retryAfterSeconds()).isEqualTo(1); // 0.5 s left -> 1

        clock.advance(Duration.ofMillis(100));
        assertThat(limiter.tryConsume("a").retryAfterSeconds()).isEqualTo(1); // 0.4 s left -> 1
    }

    @Test
    void tokensRefillOverTime() {
        ClientRateLimiter limiter = limiter(3, Duration.ofMinutes(1), 100, Duration.ofMinutes(10));
        for (int i = 0; i < 3; i++) {
            limiter.tryConsume("a");
        }
        assertThat(limiter.tryConsume("a").allowed()).isFalse();

        clock.advance(Duration.ofSeconds(20));
        assertThat(limiter.tryConsume("a")).isEqualTo(new ClientRateLimiter.Decision(true, 0, 0));
        assertThat(limiter.tryConsume("a").allowed()).isFalse();

        clock.advance(Duration.ofMinutes(5)); // refills to capacity, never beyond
        assertThat(limiter.tryConsume("a").remaining()).isEqualTo(2);
    }

    @Test
    void clientsHaveIndependentBuckets() {
        ClientRateLimiter limiter = limiter(1, Duration.ofMinutes(1), 100, Duration.ofMinutes(10));

        assertThat(limiter.tryConsume("a").allowed()).isTrue();
        assertThat(limiter.tryConsume("a").allowed()).isFalse();
        assertThat(limiter.tryConsume("b").allowed()).isTrue();
    }

    @Test
    void idleClientsAreForgotten() {
        ClientRateLimiter limiter = limiter(3, Duration.ofMinutes(1), 100, Duration.ofMinutes(10));
        limiter.tryConsume("a");
        limiter.tryConsume("b");
        assertThat(limiter.trackedClients()).isEqualTo(2);

        clock.advance(Duration.ofMinutes(9));
        limiter.tryConsume("b"); // b stays active
        clock.advance(Duration.ofMinutes(2));

        assertThat(limiter.trackedClients()).isEqualTo(1);
    }

    @Test
    void numberOfTrackedClientsIsBounded() {
        ClientRateLimiter limiter = limiter(3, Duration.ofMinutes(1), 50, Duration.ofMinutes(10));

        for (int i = 0; i < 1_000; i++) {
            limiter.tryConsume("client-" + i);
        }

        assertThat(limiter.trackedClients()).isLessThanOrEqualTo(50);
    }

    @Test
    void rejectsIdleExpiryShorterThanRefillPeriod() {
        assertThatThrownBy(() -> limiter(3, Duration.ofMinutes(10), 100, Duration.ofMinutes(1)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("idle-expiry");
    }
}
