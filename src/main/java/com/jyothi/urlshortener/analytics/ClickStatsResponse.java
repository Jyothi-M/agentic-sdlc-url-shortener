package com.jyothi.urlshortener.analytics;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDate;
import java.util.List;

/** Click statistics for one short link. */
public record ClickStatsResponse(
        String shortCode,
        @Schema(description = "All recorded redirects") long totalClicks,
        @Schema(description = "Distinct hashed client IPs; clicks with an unknown IP are not counted")
        long uniqueVisitors,
        @Schema(description = "Clicks per UTC calendar day, oldest first; days without clicks are omitted")
        List<DailyClicks> clicksPerDay) {

    public record DailyClicks(LocalDate date, long clicks) {
    }
}
