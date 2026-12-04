package com.jyothi.urlshortener.link;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Short code generation settings under {@code app.short-code.*}.
 *
 * @param length      number of base62 characters in a generated code
 * @param maxAttempts total insert attempts before giving up on unique-constraint collisions
 */
@Validated
@ConfigurationProperties(prefix = "app.short-code")
public record ShortCodeProperties(
        @Min(1) @Max(32) int length,
        @Min(1) int maxAttempts) {
}
