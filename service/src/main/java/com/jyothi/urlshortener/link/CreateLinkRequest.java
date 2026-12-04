package com.jyothi.urlshortener.link;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Request body for creating a short link. Scheme/host rules are checked by {@link LongUrlValidator}.
 *
 * <p>{@code expiresAt} is a String, not an {@code Instant}, so it is parsed strictly by
 * {@link LinkExpiry#parse(String)} (offset required, no epoch numbers) with a specific 400 message.
 */
public record CreateLinkRequest(
        @Schema(description = "Absolute http(s) URL to shorten", example = "https://example.com/some/long/path")
        @NotBlank
        @Size(max = LongUrlValidator.MAX_LENGTH)
        String url,
        @Schema(description = "Optional expiry: ISO-8601 date-time with an offset or Z. Must be in the future and "
                + "within the configured maximum horizon (default 365 days). Omitted or null: never expires.",
                type = "string", format = "date-time", nullable = true, example = "2027-01-01T00:00:00Z")
        String expiresAt) {
}
