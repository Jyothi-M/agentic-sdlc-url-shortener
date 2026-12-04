package com.jyothi.urlshortener.common;

import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * IP hashing settings under {@code app.analytics.*}.
 *
 * @param ipHashSecret HMAC key for client IPs. Comes from the {@code IP_HASH_SECRET} environment
 *                     variable; changing it makes old and new hashes of the same IP differ.
 */
@Validated
@ConfigurationProperties(prefix = "app.analytics")
public record IpHashProperties(@NotBlank String ipHashSecret) {
}
