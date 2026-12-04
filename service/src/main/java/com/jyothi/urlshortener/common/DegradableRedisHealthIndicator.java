package com.jyothi.urlshortener.common;

import org.springframework.boot.actuate.data.redis.RedisHealthIndicator;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.boot.actuate.health.Status;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.stereotype.Component;

/**
 * Reports Redis as {@code DEGRADED} instead of {@code DOWN} when it is unreachable: Redis is only a
 * cache, so the service still works (more slowly) without it.
 *
 * <p>Named {@code redisHealthIndicator} so Spring Boot's own Redis indicator backs off; it still
 * shows up as the {@code redis} component of {@code /actuator/health}. Status order and HTTP
 * mapping for {@code DEGRADED} are in application.yml.
 */
@Component("redisHealthIndicator")
class DegradableRedisHealthIndicator implements HealthIndicator {

    static final Status DEGRADED = new Status("DEGRADED", "Redis unavailable; serving from the database");

    private final RedisHealthIndicator delegate;

    DegradableRedisHealthIndicator(RedisConnectionFactory connectionFactory) {
        this.delegate = new RedisHealthIndicator(connectionFactory);
    }

    @Override
    public Health health() {
        Health health = delegate.health();
        if (!Status.DOWN.equals(health.getStatus())) {
            return health;
        }
        return Health.status(DEGRADED).withDetails(health.getDetails()).build();
    }
}
