package com.jyothi.urlshortener.common;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Rate limiting settings under {@code app.rate-limit.*}.
 *
 * @param createLinks       limit for {@code POST /api/v1/links}, per client IP
 * @param maxTrackedClients most client buckets kept in memory; least recently used are evicted
 * @param idleExpiry        a client's bucket is dropped after this long without requests;
 *                          must be at least {@code createLinks.refillPeriod}
 */
@Validated
@ConfigurationProperties(prefix = "app.rate-limit")
public record RateLimitProperties(
        @Valid @NotNull Limit createLinks,
        @Min(1) long maxTrackedClients,
        @NotNull Duration idleExpiry) {

    /**
     * A token bucket: up to {@code capacity} requests at once, refilled evenly so that
     * {@code capacity} tokens come back over {@code refillPeriod}.
     */
    public record Limit(@Min(1) long capacity, @NotNull Duration refillPeriod) {
    }
}
