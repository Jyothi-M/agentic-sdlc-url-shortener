package com.jyothi.urlshortener.link;

import java.net.URI;
import java.time.Instant;

/** A short link as returned by the API. */
public record LinkResponse(String shortCode, String shortUrl, String longUrl, Instant createdAt) {

    static LinkResponse from(Link link, URI baseUrl) {
        return new LinkResponse(link.getShortCode(), shortUrl(baseUrl, link.getShortCode()),
                link.getLongUrl(), link.getCreatedAt());
    }

    private static String shortUrl(URI baseUrl, String shortCode) {
        String base = baseUrl.toString();
        return (base.endsWith("/") ? base : base + "/") + shortCode;
    }
}
