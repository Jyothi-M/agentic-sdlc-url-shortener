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
    private final ShortCodeProperties properties;
    private final Clock clock;
    private final LinkLookup linkLookup;

    public LinkService(LinkRepository repository, ShortCodeGenerator generator, LongUrlValidator urlValidator,
                       ShortCodeProperties properties, Clock clock, LinkLookup linkLookup) {
        this.repository = repository;
        this.generator = generator;
        this.urlValidator = urlValidator;
        this.properties = properties;
        this.clock = clock;
        this.linkLookup = linkLookup;
    }

    /**
     * Validates the URL and stores it under a new random short code. Every call creates a new code,
     * even for a URL that was shortened before.
     *
     * <p>Not {@code @Transactional} on purpose: each insert attempt runs in its own transaction
     * (via {@code saveAndFlush}), because a unique violation aborts the surrounding Postgres
     * transaction and would make a retry inside it impossible.
     *
     * @throws InvalidUrlException         if the URL is not acceptable
     * @throws ShortCodeExhaustedException if every attempt collided with an existing code
     */
    public Link create(String longUrl) {
        urlValidator.validate(longUrl);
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
