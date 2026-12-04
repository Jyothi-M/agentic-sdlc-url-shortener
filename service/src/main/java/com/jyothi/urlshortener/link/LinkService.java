package com.jyothi.urlshortener.link;

import java.time.Clock;
import java.time.Instant;
import org.hibernate.exception.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Creates and resolves short links. */
@Service
public class LinkService {

    /** Name of the unique constraint on {@code url_mapping.short_code} (see V1 migration). */
    static final String SHORT_CODE_CONSTRAINT = "uq_url_mapping_short_code";

    private static final Logger log = LoggerFactory.getLogger(LinkService.class);

    private final LinkRepository repository;
    private final ShortCodeGenerator generator;
    private final LongUrlValidator urlValidator;
    private final ShortCodeProperties properties;
    private final Clock clock;
    private final LinkLookup linkLookup;
    private final LinkExpiryProperties expiryProperties;

    public LinkService(LinkRepository repository, ShortCodeGenerator generator, LongUrlValidator urlValidator,
                       ShortCodeProperties properties, Clock clock, LinkLookup linkLookup,
                       LinkExpiryProperties expiryProperties) {
        this.repository = repository;
        this.generator = generator;
        this.urlValidator = urlValidator;
        this.properties = properties;
        this.clock = clock;
        this.linkLookup = linkLookup;
        this.expiryProperties = expiryProperties;
    }

    /** Creates a link that never expires. See {@link #create(String, String)}. */
    public Link create(String longUrl) {
        return create(longUrl, null);
    }

    /**
     * Validates the URL and stores it under a new random short code. Every call creates a new code,
     * even for a URL that was shortened before.
     *
     * <p>Not {@code @Transactional} on purpose: each insert attempt runs in its own transaction
     * (via {@code saveAndFlush}), because a unique violation aborts the surrounding Postgres
     * transaction and would make a retry inside it impossible.
     *
     * <p>{@code expiresAt} is optional ({@code null}: never expires). Otherwise it must be an ISO-8601
     * date-time with an offset, not already expired now, and at most {@code app.link-expiry.max-horizon}
     * ahead. Everything is validated before a code is generated.
     *
     * @throws InvalidUrlException         if the URL is not acceptable
     * @throws InvalidExpiryException      if the expiry is malformed, not in the future, or too far ahead
     * @throws ShortCodeExhaustedException if every attempt collided with an existing code
     */
    public Link create(String longUrl, String expiresAt) {
        urlValidator.validate(longUrl);
        Instant now = clock.instant();
        Instant expiry = validateExpiry(expiresAt, now);
        int maxAttempts = properties.maxAttempts();
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            String code = generator.generate();
            try {
                return repository.saveAndFlush(new Link(code, longUrl, now, expiry));
            } catch (DataIntegrityViolationException e) {
                if (!isShortCodeCollision(e)) {
                    throw e;
                }
                log.warn("Short code collision on attempt {}/{}", attempt, maxAttempts);
            }
        }
        throw new ShortCodeExhaustedException(maxAttempts);
    }

    /**
     * Resolves a short code for a redirect. Served from the Redis cache when possible. Expiry is
     * checked on every call, whether the target came from the cache or the database, so a cached
     * entry can never keep an expired link redirecting.
     *
     * @throws LinkNotFoundException if no link has this short code
     * @throws LinkExpiredException  if the link has expired
     */
    public LinkTarget resolve(String shortCode) {
        LinkTarget target = linkLookup.findByShortCode(shortCode)
                .orElseThrow(() -> new LinkNotFoundException(shortCode));
        if (target.isExpired(clock.instant())) {
            throw new LinkExpiredException(target.shortCode(), target.expiresAt());
        }
        return target;
    }

    /** Whether {@code link} is expired now, per the injected clock. Feeds the {@code expired} response flags. */
    public boolean isExpired(Link link) {
        return link.isExpired(clock.instant());
    }

    /**
     * Loads the full link from the database (never cached). For the details and stats endpoints.
     *
     * @throws LinkNotFoundException if no link has this short code
     */
    @Transactional(readOnly = true)
    public Link getByShortCode(String shortCode) {
        return repository.findByShortCode(shortCode)
                .orElseThrow(() -> new LinkNotFoundException(shortCode));
    }

    /** Parses and checks the optional expiry; {@code null} in, {@code null} out (never expires). */
    private Instant validateExpiry(String raw, Instant now) {
        Instant expiresAt = LinkExpiry.parse(raw);
        if (expiresAt == null) {
            return null;
        }
        if (LinkExpiry.isExpired(expiresAt, now)) {
            throw new InvalidExpiryException("expiresAt must be in the future.");
        }
        if (expiresAt.isAfter(now.plus(expiryProperties.maxHorizon()))) {
            throw new InvalidExpiryException(
                    "expiresAt must be at most " + expiryProperties.maxHorizon() + " in the future.");
        }
        return expiresAt;
    }

    private static boolean isShortCodeCollision(DataIntegrityViolationException e) {
        return e.getCause() instanceof ConstraintViolationException cve
                && SHORT_CODE_CONSTRAINT.equalsIgnoreCase(cve.getConstraintName());
    }
}
