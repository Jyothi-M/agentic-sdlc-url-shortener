package com.jyothi.urlshortener.analytics;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/** Click statistics for one short link. */
public record ClickStatsResponse(
        @Schema(example = "Ab3dE9x") String shortCode,
        @Schema(description = "All recorded redirects", example = "42") long totalClicks,
        @Schema(description = "Distinct hashed client IPs; clicks with an unknown IP are not counted", example = "17")
        long uniqueVisitors,
        @Schema(description = "Clicks per UTC calendar day, oldest first; days without clicks are omitted")
        List<DailyClicks> clicksPerDay,
        @Schema(description = "Expiry (UTC); null = never expires", nullable = true, example = "2027-01-01T00:00:00Z")
        Instant expiresAt,
        @Schema(description = "Whether the link has expired (now >= expiresAt)", example = "false")
        boolean expired) {

    public record DailyClicks(
            @Schema(description = "UTC calendar day", example = "2026-12-03") LocalDate date,
            @Schema(example = "12") long clicks) {
    }
}
