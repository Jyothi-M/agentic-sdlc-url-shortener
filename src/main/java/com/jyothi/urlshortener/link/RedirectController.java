package com.jyothi.urlshortener.link;

import io.swagger.v3.oas.annotations.Operation;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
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
 * <p>The client IP is the connection's remote address. Behind a trusted proxy, set
 * {@code server.forward-headers-strategy} so Spring resolves it from {@code X-Forwarded-For}.
 *
 * <p>The path only matches alphanumerics, so paths like {@code /swagger-ui.html} or
 * {@code /favicon.ico} never reach this controller.
 */
@RestController
class RedirectController {

    private final LinkService linkService;
    private final ClickPublisher clickPublisher;

    RedirectController(LinkService linkService, ClickPublisher clickPublisher) {
        this.linkService = linkService;
        this.clickPublisher = clickPublisher;
    }

    @Operation(summary = "Redirect to the long URL (302)")
    @GetMapping("/{shortCode:[0-9A-Za-z]{1,32}}")
    ResponseEntity<Void> redirect(@PathVariable String shortCode, HttpServletRequest request) {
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
