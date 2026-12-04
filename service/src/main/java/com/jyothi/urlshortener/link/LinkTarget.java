package com.jyothi.urlshortener.link;

/**
 * The minimum the redirect path needs about a link. This, not the JPA entity, is what gets cached
 * (as JSON) in Redis.
 *
 * <p>When link expiry is added, this record needs {@code expiresAt} and the cache entry's TTL must
 * not outlive it (see CLAUDE.md).
 */
public record LinkTarget(long id, String shortCode, String longUrl) {

    static LinkTarget from(Link link) {
        return new LinkTarget(link.getId(), link.getShortCode(), link.getLongUrl());
    }
}
