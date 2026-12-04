package com.jyothi.urlshortener.link;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Duration;
import org.springframework.boot.autoconfigure.cache.RedisCacheManagerBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.cache.RedisCacheWriter;
import org.springframework.data.redis.serializer.Jackson2JsonRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializationContext.SerializationPair;

/**
 * Redis settings for the {@value LinkLookup#CACHE_NAME} cache: keys {@code link:v2:<shortCode>},
 * values as JSON of the {@link LinkTarget} record, TTL from {@code app.link-cache.ttl}, capped at
 * the time left until the link expires.
 *
 * <p>The {@code v2} key version was introduced with link expiry: entries written before it have no
 * {@code expiresAt} and are never read (they lapse within the old TTL). The TTL cap only keeps Redis
 * tidy; correctness comes from {@link LinkService#resolve} re-checking expiry on every cache hit.
 *
 * <p>JSON is typed to {@link LinkTarget} (no embedded class names), so it is readable in
 * {@code redis-cli} and cannot be abused to instantiate arbitrary classes, unlike JDK serialization.
 * Null values are disabled here explicitly: Boot's {@code spring.cache.redis.*} defaults do not
 * apply to a cache that has its own configuration.
 */
@Configuration(proxyBeanMethods = false)
class LinkCacheConfig {

    static final String KEY_PREFIX = "link:v2:";

    /** Spring treats a zero or negative TTL as "never expire", so never go below this. */
    static final Duration MIN_TTL = Duration.ofSeconds(1);

    @Bean
    RedisCacheManagerBuilderCustomizer linkCacheCustomizer(LinkCacheProperties properties, ObjectMapper objectMapper,
                                                           Clock clock) {
        RedisCacheConfiguration config = RedisCacheConfiguration.defaultCacheConfig()
                .entryTtl(ttlFunction(properties.ttl(), clock))
                .disableCachingNullValues()
                .computePrefixWith(cacheName -> KEY_PREFIX)
                .serializeValuesWith(SerializationPair.fromSerializer(
                        new Jackson2JsonRedisSerializer<>(objectMapper, LinkTarget.class)));
        return builder -> builder.withCacheConfiguration(LinkLookup.CACHE_NAME, config);
    }

    /** {@code min(configured TTL, time until expiry)}, at least {@link #MIN_TTL}. */
    static RedisCacheWriter.TtlFunction ttlFunction(Duration configuredTtl, Clock clock) {
        return (key, value) -> {
            if (value instanceof LinkTarget target && target.expiresAt() != null) {
                Duration untilExpiry = Duration.between(clock.instant(), target.expiresAt());
                Duration ttl = untilExpiry.compareTo(configuredTtl) < 0 ? untilExpiry : configuredTtl;
                return ttl.compareTo(MIN_TTL) < 0 ? MIN_TTL : ttl;
            }
            return configuredTtl;
        };
    }
}
