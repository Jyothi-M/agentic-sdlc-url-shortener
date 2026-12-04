package com.jyothi.urlshortener.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.springframework.boot.actuate.health.Health;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.connection.RedisConnectionFactory;

class DegradableRedisHealthIndicatorTest {

    @Test
    void reportsDegradedWithDetailsWhenRedisIsUnreachable() {
        RedisConnectionFactory factory = mock(RedisConnectionFactory.class);
        when(factory.getConnection()).thenThrow(new RedisConnectionFailureException("connection refused"));

        Health health = new DegradableRedisHealthIndicator(factory).health();

        assertThat(health.getStatus()).isEqualTo(DegradableRedisHealthIndicator.DEGRADED);
        assertThat(health.getDetails()).containsKey("error");
    }
}
