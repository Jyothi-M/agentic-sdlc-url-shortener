package com.jyothi.urlshortener.common;

import static org.assertj.core.api.Assertions.assertThatCode;

import org.junit.jupiter.api.Test;
import org.springframework.cache.Cache;
import org.springframework.cache.concurrent.ConcurrentMapCache;
import org.springframework.dao.QueryTimeoutException;

class FallThroughCacheErrorHandlerTest {

    private final FallThroughCacheErrorHandler handler = new FallThroughCacheErrorHandler();
    private final Cache cache = new ConcurrentMapCache("links");
    private final RuntimeException redisDown = new QueryTimeoutException("Redis command timed out");

    @Test
    void swallowsEveryKindOfCacheError() {
        assertThatCode(() -> {
            handler.handleCacheGetError(redisDown, cache, "abc1234");
            handler.handleCachePutError(redisDown, cache, "abc1234", "value");
            handler.handleCacheEvictError(redisDown, cache, "abc1234");
            handler.handleCacheClearError(redisDown, cache);
        }).doesNotThrowAnyException();
    }
}
