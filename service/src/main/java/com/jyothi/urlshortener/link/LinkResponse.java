package com.jyothi.urlshortener.link;

import io.swagger.v3.oas.annotations.media.Schema;
import java.net.URI;
import java.time.Instant;

/** A short link as returned by the API. */
public record LinkResponse(
        @Schema(description = "7-character base62 code, case-sensitive", example = "Ab3dE9x") String shortCode,
        @Schema(description = "Full short link to share", example = "http://localhost:8080/Ab3dE9x") String shortUrl,
        @Schema(description = "Destination URL, as submitted",
                example = "https://example.com/some/very/long/path?with=query")
        String longUrl,
        @Schema(description = "Creation time (UTC)", example = "2026-12-03T10:15:30Z") Instant createdAt,
        @Schema(description = "Expiry (UTC); null = never expires", nullable = true, example = "2027-01-01T00:00:00Z")
        Instant expiresAt,
        @Schema(description = "Whether the link has expired (now >= expiresAt); expired links no longer redirect",
                example = "false")
        boolean expired) {

    static LinkResponse from(Link link, URI baseUrl, boolean expired) {
        return new LinkResponse(link.getShortCode(), shortUrl(baseUrl, link.getShortCode()),
                link.getLongUrl(), link.getCreatedAt(), link.getExpiresAt(), expired);
    }

    private static String shortUrl(URI baseUrl, String shortCode) {
        String base = baseUrl.toString();
        return (base.endsWith("/") ? base : base + "/") + shortCode;
    }
}
