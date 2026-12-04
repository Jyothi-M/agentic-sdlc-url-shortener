package com.jyothi.urlshortener.link;

import java.util.Optional;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Component;

/**
 * Cache-aside lookup of short code → {@link LinkTarget} for the redirect path.
 *
 * <p>A separate bean so that {@code @Cacheable} goes through the Spring proxy. Hits are served from
 * Redis (key {@code link:v2:<shortCode>}); misses query Postgres and cache the result only when the
 * link exists, so an unknown code is never cached. Redis errors are logged and fall through to
 * Postgres (see {@code common.FallThroughCacheErrorHandler}).
 */
@Component
public class LinkLookup {

    static final String CACHE_NAME = "links";

    private final LinkRepository repository;

    public LinkLookup(LinkRepository repository) {
        this.repository = repository;
    }

    /** {@code #result} is the unwrapped Optional value, so an empty result is not cached. */
    @Cacheable(cacheNames = CACHE_NAME, unless = "#result == null")
    public Optional<LinkTarget> findByShortCode(String shortCode) {
        return repository.findByShortCode(shortCode).map(LinkTarget::from);
    }
}
