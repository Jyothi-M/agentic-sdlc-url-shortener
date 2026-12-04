package com.jyothi.urlshortener.common;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cache.Cache;
import org.springframework.cache.interceptor.CacheErrorHandler;

/**
 * Treats the cache as optional. A failed read behaves like a miss (the method runs and reads the
 * database), and a failed write, evict or clear is skipped. Each failure is logged as a warning
 * without a stack trace.
 *
 * <p>This keeps redirects working when Redis is down or slow. Each cache call then costs up to
 * {@code spring.data.redis.timeout} before falling through.
 */
class FallThroughCacheErrorHandler implements CacheErrorHandler {

    private static final Logger log = LoggerFactory.getLogger(FallThroughCacheErrorHandler.class);

    @Override
    public void handleCacheGetError(RuntimeException e, Cache cache, Object key) {
        warn("get", cache, e);
    }

    @Override
    public void handleCachePutError(RuntimeException e, Cache cache, Object key, Object value) {
        warn("put", cache, e);
    }

    @Override
    public void handleCacheEvictError(RuntimeException e, Cache cache, Object key) {
        warn("evict", cache, e);
    }

    @Override
    public void handleCacheClearError(RuntimeException e, Cache cache) {
        warn("clear", cache, e);
    }

    private static void warn(String operation, Cache cache, RuntimeException e) {
        log.warn("Cache {} failed on '{}', falling through: {}", operation, cache.getName(), e.toString());
    }
}
