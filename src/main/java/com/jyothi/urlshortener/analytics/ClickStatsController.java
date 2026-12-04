package com.jyothi.urlshortener.analytics;

import io.swagger.v3.oas.annotations.Operation;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
class ClickStatsController {

    private final ClickStatsService statsService;

    ClickStatsController(ClickStatsService statsService) {
        this.statsService = statsService;
    }

    @Operation(summary = "Get click statistics for a short link",
            description = "Clicks are recorded asynchronously, so a redirect may take a moment to appear here.")
    @GetMapping("/api/v1/links/{shortCode}/stats")
    ClickStatsResponse stats(@PathVariable String shortCode) {
        return statsService.getStats(shortCode);
    }
}
