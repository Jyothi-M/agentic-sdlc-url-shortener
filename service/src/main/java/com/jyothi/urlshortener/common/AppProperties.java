package com.jyothi.urlshortener.common;

import jakarta.validation.constraints.NotNull;
import java.net.URI;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Application-wide settings under {@code app.*}.
 *
 * @param baseUrl public base URL that short links are served from, e.g. {@code https://sho.rt}
 */
@Validated
@ConfigurationProperties(prefix = "app")
public record AppProperties(@NotNull URI baseUrl) {
}
