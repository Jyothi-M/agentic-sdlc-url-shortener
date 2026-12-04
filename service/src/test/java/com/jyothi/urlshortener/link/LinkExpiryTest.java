package com.jyothi.urlshortener.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The single expiry rule ({@code now >= expiresAt}) and strict parsing of {@code expiresAt}. */
class LinkExpiryTest {

    private static final Instant EXPIRES_AT = Instant.parse("2027-01-01T00:00:00Z");

    @Test
    void nullExpiryNeverExpires() {
        assertThat(LinkExpiry.isExpired(null, Instant.MAX)).isFalse();
    }

    @Test
    void notExpiredOneMillisecondBefore() {
        assertThat(LinkExpiry.isExpired(EXPIRES_AT, EXPIRES_AT.minusMillis(1))).isFalse();
    }

    @Test
    void expiredExactlyAtExpiresAt() {
        assertThat(LinkExpiry.isExpired(EXPIRES_AT, EXPIRES_AT)).isTrue();
    }

    @Test
    void expiredOneMillisecondAfter() {
        assertThat(LinkExpiry.isExpired(EXPIRES_AT, EXPIRES_AT.plusMillis(1))).isTrue();
    }

    @Test
    void linkAndLinkTargetUseTheSameRule() {
        Link link = new Link("abc1234", "https://example.com", EXPIRES_AT.minusSeconds(60), EXPIRES_AT);
        LinkTarget target = new LinkTarget(1L, "abc1234", "https://example.com", EXPIRES_AT);

        for (long offsetMillis : new long[] {-1, 0, 1}) {
            Instant now = EXPIRES_AT.plusMillis(offsetMillis);
            boolean expected = offsetMillis >= 0;
            assertThat(link.isExpired(now)).as("Link at %+d ms", offsetMillis).isEqualTo(expected);
            assertThat(target.isExpired(now)).as("LinkTarget at %+d ms", offsetMillis).isEqualTo(expected);
        }
        assertThat(new Link("abc1234", "https://example.com", EXPIRES_AT).isExpired(Instant.MAX)).isFalse();
        assertThat(new LinkTarget(1L, "abc1234", "https://example.com", null).isExpired(Instant.MAX)).isFalse();
    }

    @Test
    void parseNullIsNeverExpires() {
        assertThat(LinkExpiry.parse(null)).isNull();
    }

    @Test
    void parseAcceptsZulu() {
        assertThat(LinkExpiry.parse("2027-01-01T00:00:00Z")).isEqualTo(EXPIRES_AT);
    }

    @Test
    void parseConvertsOffsetToUtc() {
        assertThat(LinkExpiry.parse("2027-01-01T02:00:00+02:00")).isEqualTo(EXPIRES_AT);
        assertThat(LinkExpiry.parse("2026-12-31T19:00:00-05:00")).isEqualTo(EXPIRES_AT);
    }

    @Test
    void parseTruncatesToMicroseconds() {
        assertThat(LinkExpiry.parse("2027-01-01T00:00:00.123456789Z"))
                .isEqualTo(Instant.parse("2027-01-01T00:00:00.123456Z"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "2027-01-01T00:00:00",      // no offset
            "2027-01-01",               // date only
            "1798761600",               // epoch seconds
            "1798761600000",            // epoch millis
            "tomorrow",
            "",
            "2027-13-01T00:00:00Z",     // invalid month
            "2027-01-01 00:00:00Z"      // space instead of T
    })
    void parseRejectsValuesWithoutAnIsoOffsetDateTime(String raw) {
        assertThatThrownBy(() -> LinkExpiry.parse(raw))
                .isInstanceOf(InvalidExpiryException.class)
                .hasMessage("expiresAt must be an ISO-8601 date-time with an offset, e.g. 2027-01-01T00:00:00Z.")
                .satisfies(e -> {
                    InvalidExpiryException ex = (InvalidExpiryException) e;
                    assertThat(ex.getStatusCode().value()).isEqualTo(400);
                    assertThat(ex.getBody().getTitle()).isEqualTo("Invalid expiry");
                });
    }
}
