package com.jyothi.urlshortener.link;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Request body for creating a short link. Scheme/host rules are checked by {@link LongUrlValidator}. */
public record CreateLinkRequest(
        @Schema(description = "Absolute http(s) URL to shorten", example = "https://example.com/some/long/path")
        @NotBlank
        @Size(max = LongUrlValidator.MAX_LENGTH)
        String url) {
}
