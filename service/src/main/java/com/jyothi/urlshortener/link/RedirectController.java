package com.jyothi.urlshortener.link;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/**
 * Redirects a short code to its long URL.
 *
 * <p>Uses 302 (never 301) with {@code Cache-Control: no-store} so browsers come back on every
 * click and analytics see it. Each GET redirect publishes a {@link LinkClickedEvent}; recording
 * it happens asynchronously elsewhere and can never fail the redirect. HEAD requests get the same
 * redirect but are not counted.
 *
 * <p>Expiry is enforced in {@link LinkService#resolve}, before any click is published, so an expired
 * link answers 410 (with {@code Cache-Control: no-store}) and is never counted.
 *
 * <p>The client IP is the connection's remote address. Behind a trusted proxy, set
 * {@code server.forward-headers-strategy} so Spring resolves it from {@code X-Forwarded-For}.
 *
 * <p>The path only matches alphanumerics, so paths like {@code /swagger-ui.html} or
 * {@code /favicon.ico} never reach this controller.
 */
@Tag(name = "Redirect", description = "Follow a short link")
@RestController
class RedirectController {

    private final LinkService linkService;
    private final ClickPublisher clickPublisher;

    RedirectController(LinkService linkService, ClickPublisher clickPublisher) {
        this.linkService = linkService;
        this.clickPublisher = clickPublisher;
    }

    @Operation(summary = "Redirect to the long URL (302)",
            description = "Each GET records one click, asynchronously. HEAD gets the same redirect but is not "
                    + "counted. An expired link returns 410 Gone (no-store, not counted). Never rate-limited. Swagger UI's \"Try it out\" follows the redirect, so use curl "
                    + "to see the 302 itself.")
    @ApiResponse(responseCode = "302", description = "Redirect to the long URL",
            headers = {
                    @Header(name = "Location", description = "The long URL",
                            schema = @Schema(type = "string",
                                    example = "https://example.com/some/very/long/path?with=query")),
                    @Header(name = "Cache-Control", description = "Always no-store, so every click reaches the service",
                            schema = @Schema(type = "string", example = "no-store"))
            })
    @ApiResponse(responseCode = "404", description = "No link with this short code",
            content = @Content(mediaType = "application/problem+json",
                    schema = @Schema(implementation = ProblemDetail.class),
                    examples = @ExampleObject(name = "notFound", value = LinkApiExamples.NOT_FOUND)))
    @ApiResponse(responseCode = "410", description = "The link has expired (now >= expiresAt); no click is recorded",
            headers = @Header(name = "Cache-Control", description = "Always no-store",
                    schema = @Schema(type = "string", example = "no-store")),
            content = @Content(mediaType = "application/problem+json",
                    schema = @Schema(implementation = ProblemDetail.class),
                    examples = @ExampleObject(name = "expired", value = LinkApiExamples.EXPIRED)))
    @GetMapping("/{shortCode:[0-9A-Za-z]{1,32}}")
    ResponseEntity<Void> redirect(
            @Parameter(description = "Short code (case-sensitive, letters and digits)",
                    example = LinkApiExamples.SHORT_CODE)
            @PathVariable String shortCode,
            HttpServletRequest request) {
        LinkTarget link = linkService.resolve(shortCode);
        // Spring also routes HEAD here. HEAD is a probe (link checkers, previews), not a visit.
        if (HttpMethod.GET.matches(request.getMethod())) {
            clickPublisher.linkClicked(link.id(), request.getRemoteAddr(),
                    request.getHeader(HttpHeaders.USER_AGENT), request.getHeader(HttpHeaders.REFERER));
        }
        return ResponseEntity.status(HttpStatus.FOUND)
                .location(URI.create(link.longUrl()))
                .cacheControl(CacheControl.noStore())
                .build();
    }
}
