package com.jyothi.urlshortener.link;

import java.time.Instant;

/**
 * Published (as a Spring application event) every time a short link redirects.
 *
 * <p>This is the only way click data leaves the {@code link} package. It carries the already
 * hashed client IP, never the raw address.
 *
 * @param linkId    id of the link that was clicked
 * @param clickedAt when the redirect happened
 * @param ipHash    HMAC of the client IP, or {@code null} if unknown
 * @param userAgent raw {@code User-Agent} header, may be {@code null} or long
 * @param referrer  raw {@code Referer} header, may be {@code null} or long
 */
public record LinkClickedEvent(long linkId, Instant clickedAt, String ipHash, String userAgent, String referrer) {
}
