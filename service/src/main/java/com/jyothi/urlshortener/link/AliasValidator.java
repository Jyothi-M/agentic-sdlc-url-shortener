package com.jyothi.urlshortener.link;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Checks a user-supplied custom alias: {@value #MIN_LENGTH}-{@value #MAX_LENGTH} ASCII letters, digits,
 * {@code -} and {@code _}, starting and ending with a letter or digit, and not a reserved word
 * (compared case-insensitively against the whole alias). Aliases themselves are case-sensitive.
 */
@Component
public class AliasValidator {

    static final int MIN_LENGTH = 3;
    static final int MAX_LENGTH = 32;

    /** Same rule as the OpenAPI schema on {@link CreateLinkRequest#alias()}. */
    static final String ALIAS_REGEX = "^[0-9A-Za-z](?:[0-9A-Za-z_-]{1,30})[0-9A-Za-z]$";
    static final Pattern ALIAS_PATTERN = Pattern.compile(ALIAS_REGEX);

    /** Names that clash with our routes and tooling. Lower case; compared with {@link Locale#ROOT}. */
    static final Set<String> RESERVED =
            Set.of("api", "actuator", "swagger-ui", "swagger", "v3", "health", "error", "admin");

    /** @throws InvalidAliasException if the alias is not acceptable; {@code alias} must not be null */
    public void validate(String alias) {
        if (alias.isBlank()) {
            throw new InvalidAliasException("Alias must not be blank.");
        }
        if (alias.length() < MIN_LENGTH || alias.length() > MAX_LENGTH) {
            throw new InvalidAliasException("Alias must be " + MIN_LENGTH + "-" + MAX_LENGTH + " characters.");
        }
        if (!ALIAS_PATTERN.matcher(alias).matches()) {
            throw new InvalidAliasException("Alias may contain only letters, digits, '-' and '_', "
                    + "and must start and end with a letter or digit.");
        }
        if (RESERVED.contains(alias.toLowerCase(Locale.ROOT))) {
            throw new InvalidAliasException("Alias '" + alias + "' is reserved.");
        }
    }
}
