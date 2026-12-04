package com.jyothi.urlshortener.link;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/** A short code mapped to its destination URL. Immutable once created. */
@Entity
@Table(name = "url_mapping")
public class Link {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "short_code", nullable = false, updatable = false, length = 32)
    private String shortCode;

    @Column(name = "long_url", nullable = false, updatable = false, columnDefinition = "TEXT")
    private String longUrl;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /** When the link stops redirecting; {@code null} means never. Set at creation only. */
    @Column(name = "expires_at", updatable = false)
    private Instant expiresAt;

    protected Link() {
        // for JPA
    }

    /** A link that never expires. */
    public Link(String shortCode, String longUrl, Instant createdAt) {
        this(shortCode, longUrl, createdAt, null);
    }

    public Link(String shortCode, String longUrl, Instant createdAt, Instant expiresAt) {
        this.shortCode = shortCode;
        this.longUrl = longUrl;
        this.createdAt = createdAt;
        this.expiresAt = expiresAt;
    }

    /** Whether the link is expired at {@code now} (see {@link LinkExpiry#isExpired}). */
    public boolean isExpired(Instant now) {
        return LinkExpiry.isExpired(expiresAt, now);
    }

    public Long getId() {
        return id;
    }

    public String getShortCode() {
        return shortCode;
    }

    public String getLongUrl() {
        return longUrl;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }
}
