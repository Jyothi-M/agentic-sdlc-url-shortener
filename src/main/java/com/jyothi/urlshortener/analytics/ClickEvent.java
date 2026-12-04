package com.jyothi.urlshortener.analytics;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** One redirect of a short link. Append-only. Stores a hashed IP, never the raw address. */
@Entity
@Table(name = "click_event")
public class ClickEvent {

    /** Column limits from the V2 migration; longer header values are truncated to fit. */
    static final int USER_AGENT_MAX_LENGTH = 512;
    static final int REFERRER_MAX_LENGTH = 2048;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "url_mapping_id", nullable = false, updatable = false)
    private Long linkId;

    @Column(name = "clicked_at", nullable = false, updatable = false)
    private Instant clickedAt;

    /** {@code CHAR(64)} in the schema, so it is mapped as CHAR for {@code ddl-auto: validate}. */
    @Column(name = "ip_hash", updatable = false, length = 64)
    @JdbcTypeCode(SqlTypes.CHAR)
    private String ipHash;

    @Column(name = "user_agent", updatable = false, length = USER_AGENT_MAX_LENGTH)
    private String userAgent;

    @Column(name = "referrer", updatable = false, length = REFERRER_MAX_LENGTH)
    private String referrer;

    protected ClickEvent() {
        // for JPA
    }

    /** Header values longer than their column are truncated. */
    public ClickEvent(long linkId, Instant clickedAt, String ipHash, String userAgent, String referrer) {
        this.linkId = linkId;
        this.clickedAt = clickedAt;
        this.ipHash = ipHash;
        this.userAgent = truncate(userAgent, USER_AGENT_MAX_LENGTH);
        this.referrer = truncate(referrer, REFERRER_MAX_LENGTH);
    }

    static String truncate(String value, int maxLength) {
        if (value == null || value.length() <= maxLength) {
            return value;
        }
        // Don't cut a surrogate pair in half, which would leave an invalid character.
        int end = Character.isHighSurrogate(value.charAt(maxLength - 1)) ? maxLength - 1 : maxLength;
        return value.substring(0, end);
    }

    public Long getId() {
        return id;
    }

    public Long getLinkId() {
        return linkId;
    }

    public Instant getClickedAt() {
        return clickedAt;
    }

    public String getIpHash() {
        return ipHash;
    }

    public String getUserAgent() {
        return userAgent;
    }

    public String getReferrer() {
        return referrer;
    }
}
