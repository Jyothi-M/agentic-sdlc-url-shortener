package com.jyothi.urlshortener.analytics;

import com.jyothi.urlshortener.link.LinkApiExamples;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Analytics", description = "Click statistics per short link")
@RestController
class ClickStatsController {

    static final String STATS_EXAMPLE = """
            {
              "shortCode": "Ab3dE9x",
              "totalClicks": 42,
              "uniqueVisitors": 17,
              "clicksPerDay": [
                {"date": "2026-12-02", "clicks": 30},
                {"date": "2026-12-03", "clicks": 12}
              ]
            }""";

    private final ClickStatsService statsService;

    ClickStatsController(ClickStatsService statsService) {
        this.statsService = statsService;
    }

    @Operation(summary = "Get click statistics for a short link",
            description = "Clicks are recorded asynchronously, so a redirect may take a moment to appear here.")
    @ApiResponse(responseCode = "200", description = "Click statistics",
            content = @Content(mediaType = "application/json",
                    schema = @Schema(implementation = ClickStatsResponse.class),
                    examples = @ExampleObject(name = "stats", value = STATS_EXAMPLE)))
    @ApiResponse(responseCode = "404", description = "No link with this short code",
            content = @Content(mediaType = "application/problem+json",
                    schema = @Schema(implementation = ProblemDetail.class),
                    examples = @ExampleObject(name = "notFound", value = LinkApiExamples.NOT_FOUND)))
    @GetMapping("/api/v1/links/{shortCode}/stats")
    ClickStatsResponse stats(
            @Parameter(description = "Short code (case-sensitive)", example = LinkApiExamples.SHORT_CODE)
            @PathVariable String shortCode) {
        return statsService.getStats(shortCode);
    }
}
