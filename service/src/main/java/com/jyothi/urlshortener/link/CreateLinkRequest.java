package com.jyothi.urlshortener.link;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Request body for creating a short link. Scheme/host rules are checked by {@link LongUrlValidator}.
 * The optional {@code alias} has no Bean Validation annotations on purpose: every alias error comes
 * from {@link AliasValidator}, in one ProblemDetail shape ({@code title: "Invalid alias"}).
 */
public record CreateLinkRequest(
        @Schema(description = "Absolute http(s) URL to shorten", example = "https://example.com/some/long/path")
        @NotBlank
        @Size(max = LongUrlValidator.MAX_LENGTH)
        String url,

        @Schema(description = "Optional custom short code. 3-32 characters: letters, digits, '-' and '_', "
                + "starting and ending with a letter or digit. Case-sensitive. Reserved (any case): "
                + "api, actuator, swagger-ui, swagger, v3, health, error, admin. "
                + "Omit or send null to get a random 7-character code. 409 if already in use.",
                example = LinkApiExamples.ALIAS, nullable = true,
                minLength = AliasValidator.MIN_LENGTH, maxLength = AliasValidator.MAX_LENGTH,
                pattern = AliasValidator.ALIAS_REGEX,
                requiredMode = Schema.RequiredMode.NOT_REQUIRED)
        String alias) {

    /** Request without an alias: a random short code is generated. */
    public CreateLinkRequest(String url) {
        this(url, null);
    }
}
