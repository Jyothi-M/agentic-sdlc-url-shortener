package com.jyothi.urlshortener.link;

import com.jyothi.urlshortener.common.AppProperties;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import org.springframework.stereotype.Component;

/**
 * Checks that a submitted long URL is safe to shorten: absolute {@code http}/{@code https} with a
 * host, at most {@value #MAX_LENGTH} characters, and not pointing at this service itself (a short
 * link to a short link can create a redirect loop).
 */
@Component
public class LongUrlValidator {

    static final int MAX_LENGTH = 2048;

    private final String ownHost;

    public LongUrlValidator(AppProperties appProperties) {
        this.ownHost = normalizeHost(appProperties.baseUrl().getHost());
    }

    /** @throws InvalidUrlException if the URL is not acceptable */
    public void validate(String url) {
        if (url == null || url.isBlank()) {
            throw new InvalidUrlException("URL must not be blank.");
        }
        if (url.length() > MAX_LENGTH) {
            throw new InvalidUrlException("URL must be at most " + MAX_LENGTH + " characters.");
        }
        URI uri;
        try {
            uri = new URI(url);
        } catch (URISyntaxException e) {
            throw new InvalidUrlException("URL is malformed.");
        }
        String scheme = uri.getScheme() == null ? null : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!"http".equals(scheme) && !"https".equals(scheme)) {
            throw new InvalidUrlException("URL must be absolute and use http or https.");
        }
        if (uri.getHost() == null || uri.getHost().isBlank()) {
            throw new InvalidUrlException("URL must include a host.");
        }
        if (normalizeHost(uri.getHost()).equals(ownHost)) {
            throw new InvalidUrlException("URL must not point to this service.");
        }
    }

    /** Lower-cases and strips a trailing dot so {@code Sho.RT.} and {@code sho.rt} compare equal. */
    private static String normalizeHost(String host) {
        String h = host.toLowerCase(Locale.ROOT);
        return h.endsWith(".") ? h.substring(0, h.length() - 1) : h;
    }
}
