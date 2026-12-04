package com.jyothi.urlshortener.link;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;

/**
 * The single expiry rule for links, plus parsing of the client-supplied {@code expiresAt}.
 *
 * <p>A link is expired when {@code now >= expiresAt} (inclusive). A {@code null} expiry never
 * expires. Every expiry decision (redirect from cache or DB, the {@code expired} flag on the details
 * and stats responses, click recording, create-time validation) goes through
 * {@link #isExpired(Instant, Instant)}.
 */
final class LinkExpiry {

    private LinkExpiry() {
    }

    /** {@code true} when {@code expiresAt} is set and {@code now} is at or after it. */
    static boolean isExpired(Instant expiresAt, Instant now) {
        return expiresAt != null && !now.isBefore(expiresAt);
    }

    /**
     * Parses an ISO-8601 date-time with an offset (e.g. {@code 2027-01-01T00:00:00Z} or
     * {@code 2027-01-01T02:00:00+02:00}) into a UTC instant truncated to microseconds, the precision
     * Postgres {@code TIMESTAMPTZ} stores.
     *
     * @return {@code null} when {@code raw} is {@code null} (never expires)
     * @throws InvalidExpiryException if the value is not an ISO-8601 date-time with an offset
     */
    static Instant parse(String raw) {
        if (raw == null) {
            return null;
        }
        try {
            return OffsetDateTime.parse(raw, DateTimeFormatter.ISO_OFFSET_DATE_TIME)
                    .toInstant()
                    .truncatedTo(ChronoUnit.MICROS);
        } catch (DateTimeParseException e) {
            throw new InvalidExpiryException(
                    "expiresAt must be an ISO-8601 date-time with an offset, e.g. 2027-01-01T00:00:00Z.");
        }
    }
}
