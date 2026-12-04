package com.jyothi.urlshortener.link;

import com.jyothi.urlshortener.common.AppProperties;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import java.net.URI;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

/** JSON API for managing short links. */
@RestController
@RequestMapping("/api/v1/links")
class LinkController {

    private final LinkService linkService;
    private final AppProperties appProperties;

    LinkController(LinkService linkService, AppProperties appProperties) {
        this.linkService = linkService;
        this.appProperties = appProperties;
    }

    @Operation(summary = "Create a short link", description = "Always creates a new short code, even for a URL shortened before.")
    @PostMapping
    ResponseEntity<LinkResponse> create(@Valid @RequestBody CreateLinkRequest request) {
        Link link = linkService.create(request.url());
        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{shortCode}")
                .buildAndExpand(link.getShortCode())
                .toUri();
        return ResponseEntity.created(location).body(LinkResponse.from(link, appProperties.baseUrl()));
    }

    @Operation(summary = "Get a short link's details")
    @GetMapping("/{shortCode}")
    LinkResponse get(@PathVariable String shortCode) {
        return LinkResponse.from(linkService.getByShortCode(shortCode), appProperties.baseUrl());
    }
}
