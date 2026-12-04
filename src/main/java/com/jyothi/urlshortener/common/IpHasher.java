package com.jyothi.urlshortener.common;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;

/**
 * Hashes client IP addresses with HMAC-SHA256 under a server-side secret.
 *
 * <p>A plain SHA-256 of an IPv4 address is reversible by brute force (only 2^32 inputs); the
 * secret key prevents that. The output is 64 lowercase hex characters, which is the only form
 * of an IP this application may store.
 */
@Component
public class IpHasher {

    private static final String ALGORITHM = "HmacSHA256";

    private final SecretKeySpec key;

    public IpHasher(IpHashProperties properties) {
        this.key = new SecretKeySpec(properties.ipHashSecret().getBytes(StandardCharsets.UTF_8), ALGORITHM);
    }

    /** @return the hex HMAC of {@code ip}, or {@code null} if the IP is unknown (null or blank) */
    public String hash(String ip) {
        if (ip == null || ip.isBlank()) {
            return null;
        }
        try {
            Mac mac = Mac.getInstance(ALGORITHM); // Mac is not thread-safe, so one per call
            mac.init(key);
            return HexFormat.of().formatHex(mac.doFinal(ip.strip().getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 unavailable", e);
        }
    }
}
