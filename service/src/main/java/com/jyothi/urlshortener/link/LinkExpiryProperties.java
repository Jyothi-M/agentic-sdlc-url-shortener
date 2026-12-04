package com.jyothi.urlshortener.link;

import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Link expiry settings under {@code app.link-expiry.*}.
 *
 * @param maxHorizon how far after "now" a client may set {@code expiresAt}; exactly {@code now + maxHorizon}
 *                   is accepted. Must be positive.
 */
@Validated
@ConfigurationProperties(prefix = "app.link-expiry")
public record LinkExpiryProperties(@NotNull Duration maxHorizon) {

    public LinkExpiryProperties {
        if (maxHorizon != null && (maxHorizon.isZero() || maxHorizon.isNegative())) {
            throw new IllegalArgumentException("app.link-expiry.max-horizon must be positive, was " + maxHorizon);
        }
    }
}
