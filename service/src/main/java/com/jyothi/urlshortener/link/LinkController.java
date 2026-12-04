package com.jyothi.urlshortener.link;

import com.jyothi.urlshortener.common.AppProperties;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.net.URI;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

/** JSON API for managing short links. */
@Tag(name = "Links", description = "Create and inspect short links")
@RestController
@RequestMapping("/api/v1/links")
class LinkController {

    private final LinkService linkService;
    private final AppProperties appProperties;

    LinkController(LinkService linkService, AppProperties appProperties) {
        this.linkService = linkService;
        this.appProperties = appProperties;
    }

    @Operation(summary = "Create a short link",
            description = "Always creates a new 7-character short code, even for a URL shortened before. "
                    + "The URL must be absolute http(s), at most 2048 characters, and must not point at this service. "
                    + "Optional expiresAt (ISO-8601 with offset) must be in the future and within the maximum "
                    + "horizon (default 365 days); omitted or null means the link never expires.")
    @ApiResponse(responseCode = "201", description = "Link created",
            headers = @Header(name = "Location", description = "URL of the new link's details",
                    schema = @Schema(type = "string", example = "http://localhost:8080/api/v1/links/Ab3dE9x")),
            content = @Content(mediaType = "application/json",
                    schema = @Schema(implementation = LinkResponse.class),
                    examples = @ExampleObject(name = "created", value = LinkApiExamples.LINK)))
    @ApiResponse(responseCode = "400", description = "Invalid URL, expiry or request body",
            content = @Content(mediaType = "application/problem+json",
                    schema = @Schema(implementation = ProblemDetail.class),
                    examples = {
                            @ExampleObject(name = "invalidUrl", value = LinkApiExamples.INVALID_URL),
                            @ExampleObject(name = "invalidExpiry", value = LinkApiExamples.INVALID_EXPIRY),
                            @ExampleObject(name = "validationFailed", value = LinkApiExamples.VALIDATION_FAILED)
                    }))
    @ApiResponse(responseCode = "503", description = "No unique short code found after 3 attempts; safe to retry",
            content = @Content(mediaType = "application/problem+json",
                    schema = @Schema(implementation = ProblemDetail.class),
                    examples = @ExampleObject(name = "codeUnavailable", value = LinkApiExamples.CODE_UNAVAILABLE)))
    @PostMapping
    ResponseEntity<LinkResponse> create(
            @io.swagger.v3.oas.annotations.parameters.RequestBody(content = @Content(
                    examples = @ExampleObject(name = "create", value = LinkApiExamples.CREATE_REQUEST)))
            @Valid @RequestBody CreateLinkRequest request) {
        Link link = linkService.create(request.url(), request.expiresAt());
        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{shortCode}")
                .buildAndExpand(link.getShortCode())
                .toUri();
        return ResponseEntity.created(location).body(toResponse(link));
    }

    @Operation(summary = "Get a short link's details",
            description = "Read from the database; never cached. Expired links are still returned (200), "
                    + "with expired=true.")
    @ApiResponse(responseCode = "200", description = "The link",
            content = @Content(mediaType = "application/json",
                    schema = @Schema(implementation = LinkResponse.class),
                    examples = @ExampleObject(name = "link", value = LinkApiExamples.LINK)))
    @ApiResponse(responseCode = "404", description = "No link with this short code",
            content = @Content(mediaType = "application/problem+json",
                    schema = @Schema(implementation = ProblemDetail.class),
                    examples = @ExampleObject(name = "notFound", value = LinkApiExamples.NOT_FOUND)))
    @GetMapping("/{shortCode}")
    LinkResponse get(@Parameter(description = "Short code (case-sensitive)", example = LinkApiExamples.SHORT_CODE)
                     @PathVariable String shortCode) {
        return toResponse(linkService.getByShortCode(shortCode));
    }

    private LinkResponse toResponse(Link link) {
        return LinkResponse.from(link, appProperties.baseUrl(), linkService.isExpired(link));
    }
}
