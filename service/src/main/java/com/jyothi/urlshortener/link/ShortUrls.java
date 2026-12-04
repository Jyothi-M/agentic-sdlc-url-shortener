package com.jyothi.urlshortener.link;

import java.net.URI;

/** Builds the public short URL for a code. Shared so every place that shows it agrees. */
final class ShortUrls {

    private ShortUrls() {
    }

    /** {@code baseUrl}, then exactly one {@code /}, then {@code shortCode}. */
    static String of(URI baseUrl, String shortCode) {
        String base = baseUrl.toString();
        return (base.endsWith("/") ? base : base + "/") + shortCode;
    }
}
