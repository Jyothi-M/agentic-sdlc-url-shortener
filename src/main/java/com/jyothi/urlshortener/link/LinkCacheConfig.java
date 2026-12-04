package com.jyothi.urlshortener.link;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.cache.RedisCacheManagerBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.serializer.Jackson2JsonRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializationContext.SerializationPair;

/**
 * Redis settings for the {@value LinkLookup#CACHE_NAME} cache: keys {@code link:<shortCode>},
 * values as JSON of the {@link LinkTarget} record, TTL from {@code app.link-cache.ttl}.
 *
 * <p>JSON is typed to {@link LinkTarget} (no embedded class names), so it is readable in
 * {@code redis-cli} and cannot be abused to instantiate arbitrary classes, unlike JDK serialization.
 * Null values are disabled here explicitly: Boot's {@code spring.cache.redis.*} defaults do not
 * apply to a cache that has its own configuration.
 */
@Configuration(proxyBeanMethods = false)
class LinkCacheConfig {

    static final String KEY_PREFIX = "link:";

    @Bean
    RedisCacheManagerBuilderCustomizer linkCacheCustomizer(LinkCacheProperties properties, ObjectMapper objectMapper) {
        RedisCacheConfiguration config = RedisCacheConfiguration.defaultCacheConfig()
                .entryTtl(properties.ttl())
                .disableCachingNullValues()
                .computePrefixWith(cacheName -> KEY_PREFIX)
                .serializeValuesWith(SerializationPair.fromSerializer(
                        new Jackson2JsonRedisSerializer<>(objectMapper, LinkTarget.class)));
        return builder -> builder.withCacheConfiguration(LinkLookup.CACHE_NAME, config);
    }
}
