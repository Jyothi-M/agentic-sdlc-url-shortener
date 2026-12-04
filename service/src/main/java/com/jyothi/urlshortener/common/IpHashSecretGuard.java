package com.jyothi.urlshortener.common;

import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

/**
 * Stops the application from starting with the well-known development IP hash secret, unless it
 * runs under the {@code local} or {@code test} profile. With a public secret, anyone could
 * reverse the stored IP hashes by brute force.
 */
@Component
class IpHashSecretGuard {

    /** The default in application.yml. Must match it. */
    static final String DEV_DEFAULT_SECRET = "local-dev-only-change-me";

    private static final Profiles DEV_PROFILES = Profiles.of("local", "test");

    IpHashSecretGuard(IpHashProperties properties, Environment environment) {
        if (DEV_DEFAULT_SECRET.equals(properties.ipHashSecret()) && !environment.acceptsProfiles(DEV_PROFILES)) {
            throw new IllegalStateException(
                    "app.analytics.ip-hash-secret is the development default. Set the IP_HASH_SECRET "
                            + "environment variable, or activate the 'local' or 'test' profile for development.");
        }
    }
}
