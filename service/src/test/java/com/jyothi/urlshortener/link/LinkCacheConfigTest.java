package com.jyothi.urlshortener.link;

import static org.assertj.core.api.Assertions.assertThat;

import com.jyothi.urlshortener.MutableClock;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.cache.RedisCacheWriter;

/** Per-entry TTL of the link cache: {@code min(configured TTL, time until expiry)}, at least 1 s. */
class LinkCacheConfigTest {

    private static final Instant NOW = Instant.parse("2026-01-02T03:04:05Z");
    private static final Duration CONFIGURED = Duration.ofHours(24);

    private final MutableClock clock = new MutableClock(NOW);
    private final RedisCacheWriter.TtlFunction ttl = LinkCacheConfig.ttlFunction(CONFIGURED, clock);

    @Test
    void keyPrefixIsVersioned() {
        assertThat(LinkCacheConfig.KEY_PREFIX).isEqualTo("link:v2:");
    }

    @Test
    void neverExpiringLinkUsesConfiguredTtl() {
        assertThat(ttlOf(null)).isEqualTo(CONFIGURED);
    }

    @Test
    void farExpiryUsesConfiguredTtl() {
        assertThat(ttlOf(NOW.plus(Duration.ofDays(30)))).isEqualTo(CONFIGURED);
    }

    @Test
    void nearExpiryCapsTtlAtTimeUntilExpiry() {
        assertThat(ttlOf(NOW.plus(Duration.ofMinutes(10)))).isEqualTo(Duration.ofMinutes(10));
    }

    @Test
    void imminentOrPastExpiryIsFlooredAtOneSecond() {
        assertThat(ttlOf(NOW.plusMillis(1))).isEqualTo(Duration.ofSeconds(1));
        assertThat(ttlOf(NOW)).isEqualTo(Duration.ofSeconds(1));
        assertThat(ttlOf(NOW.minusSeconds(3600))).isEqualTo(Duration.ofSeconds(1));
    }

    @Test
    void ttlFollowsTheInjectedClock() {
        Instant expiresAt = NOW.plus(Duration.ofHours(2));
        clock.advance(Duration.ofHours(1));
        assertThat(ttlOf(expiresAt)).isEqualTo(Duration.ofHours(1));
    }

    private Duration ttlOf(Instant expiresAt) {
        return ttl.getTimeToLive("abc1234", new LinkTarget(1L, "abc1234", "https://example.com", expiresAt));
    }
}
