package com.jyothi.urlshortener.link;

import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Redirect cache settings under {@code app.link-cache.*}.
 *
 * @param ttl how long a short code → URL mapping stays in Redis
 */
@Validated
@ConfigurationProperties(prefix = "app.link-cache")
public record LinkCacheProperties(@NotNull Duration ttl) {
}
