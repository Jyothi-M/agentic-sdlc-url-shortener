package com.jyothi.urlshortener.link;

import java.time.Instant;

/**
 * The minimum the redirect path needs about a link. This, not the JPA entity, is what gets cached
 * (as JSON) in Redis.
 *
 * <p>{@code expiresAt} is cached too, so {@link LinkService#resolve} can re-check expiry on every
 * cache hit; the per-entry TTL (see {@link LinkCacheConfig}) only keeps Redis tidy.
 *
 * @param expiresAt when the link stops redirecting; {@code null} means never
 */
public record LinkTarget(long id, String shortCode, String longUrl, Instant expiresAt) {

    static LinkTarget from(Link link) {
        return new LinkTarget(link.getId(), link.getShortCode(), link.getLongUrl(), link.getExpiresAt());
    }

    /** Whether the link is expired at {@code now} (see {@link LinkExpiry#isExpired}). */
    public boolean isExpired(Instant now) {
        return LinkExpiry.isExpired(expiresAt, now);
    }
}
