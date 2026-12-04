package com.jyothi.urlshortener.link;

import io.swagger.v3.oas.annotations.Operation;
import java.net.URI;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/**
 * Redirects a short code to its long URL.
 *
 * <p>Uses 302 (never 301) with {@code Cache-Control: no-store} so browsers come back on every
 * click and analytics see it. The path only matches alphanumerics, so paths like
 * {@code /swagger-ui.html} or {@code /favicon.ico} never reach this controller.
 */
@RestController
class RedirectController {

    private final LinkService linkService;

    RedirectController(LinkService linkService) {
        this.linkService = linkService;
    }

    @Operation(summary = "Redirect to the long URL (302)")
    @GetMapping("/{shortCode:[0-9A-Za-z]{1,32}}")
    ResponseEntity<Void> redirect(@PathVariable String shortCode) {
        Link link = linkService.getByShortCode(shortCode);
        return ResponseEntity.status(HttpStatus.FOUND)
                .location(URI.create(link.getLongUrl()))
                .cacheControl(CacheControl.noStore())
                .build();
    }
}
