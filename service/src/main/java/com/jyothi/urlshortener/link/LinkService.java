package com.jyothi.urlshortener.link;

import java.time.Clock;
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
    private final AliasValidator aliasValidator;
    private final ShortCodeProperties properties;
    private final Clock clock;
    private final LinkLookup linkLookup;

    public LinkService(LinkRepository repository, ShortCodeGenerator generator, LongUrlValidator urlValidator,
                       AliasValidator aliasValidator, ShortCodeProperties properties, Clock clock,
                       LinkLookup linkLookup) {
        this.repository = repository;
        this.generator = generator;
        this.urlValidator = urlValidator;
        this.aliasValidator = aliasValidator;
        this.properties = properties;
        this.clock = clock;
        this.linkLookup = linkLookup;
    }

    /**
     * Validates the URL and stores it under a new random short code. Every call creates a new code,
     * even for a URL that was shortened before.
     *
     * @throws InvalidUrlException         if the URL is not acceptable
     * @throws ShortCodeExhaustedException if every attempt collided with an existing code
     */
    public Link create(String longUrl) {
        return create(longUrl, null);
    }

    /**
     * Validates the URL and stores it under {@code alias} if one is given, otherwise under a new
     * random short code. The URL is validated first, so an invalid URL is reported regardless of
     * the alias.
     *
     * <p>A taken alias is detected from the database UNIQUE constraint (no check-then-insert) and is
     * never retried or replaced with a random code.
     *
     * <p>Not {@code @Transactional} on purpose: each insert attempt runs in its own transaction
     * (via {@code saveAndFlush}), because a unique violation aborts the surrounding Postgres
     * transaction and would make a retry inside it impossible.
     *
     * @param alias custom short code, or {@code null} to generate one
     * @throws InvalidUrlException         if the URL is not acceptable
     * @throws InvalidAliasException       if the alias is malformed or reserved
     * @throws AliasTakenException         if the alias is already used as a short code
     * @throws ShortCodeExhaustedException if every generated code collided with an existing code
     */
    public Link create(String longUrl, String alias) {
        urlValidator.validate(longUrl);
        if (alias == null) {
            return createWithGeneratedCode(longUrl);
        }
        aliasValidator.validate(alias);
        try {
            return repository.saveAndFlush(new Link(alias, longUrl, clock.instant()));
        } catch (DataIntegrityViolationException e) {
            if (!isShortCodeCollision(e)) {
                throw e;
            }
            log.info("Requested alias is already in use");
            throw new AliasTakenException(alias);
        }
    }

    private Link createWithGeneratedCode(String longUrl) {
        int maxAttempts = properties.maxAttempts();
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            String code = generator.generate();
            try {
                return repository.saveAndFlush(new Link(code, longUrl, clock.instant()));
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
     * Resolves a short code for a redirect. Served from the Redis cache when possible.
     *
     * @throws LinkNotFoundException if no link has this short code
     */
    public LinkTarget resolve(String shortCode) {
        return linkLookup.findByShortCode(shortCode)
                .orElseThrow(() -> new LinkNotFoundException(shortCode));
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

    private static boolean isShortCodeCollision(DataIntegrityViolationException e) {
        return e.getCause() instanceof ConstraintViolationException cve
                && SHORT_CODE_CONSTRAINT.equalsIgnoreCase(cve.getConstraintName());
    }
}
