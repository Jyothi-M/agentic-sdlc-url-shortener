package com.jyothi.urlshortener.link;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jyothi.urlshortener.common.AppProperties;
import java.net.URI;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class LongUrlValidatorTest {

    private final LongUrlValidator validator =
            new LongUrlValidator(new AppProperties(URI.create("https://sho.rt")));

    @ParameterizedTest
    @ValueSource(strings = {
            "https://example.com",
            "http://example.com/path?q=1#frag",
            "HTTPS://Example.com/Mixed/Case",
            "https://sub.sho.rt/not-us",
            "https://example.com:8443/port"
    })
    void acceptsValidUrls(String url) {
        assertThatCode(() -> validator.validate(url)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    void rejectsBlank(String url) {
        assertInvalid(url, "URL must not be blank.");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "ftp://example.com/file",
            "javascript:alert(1)",
            "mailto:someone@example.com",
            "example.com/no-scheme",
            "/relative/path"
    })
    void rejectsNonHttpOrRelative(String url) {
        assertInvalid(url, "URL must be absolute and use http or https.");
    }

    @Test
    void rejectsMalformed() {
        assertInvalid("https://exa mple.com", "URL is malformed.");
    }

    @Test
    void rejectsMissingHost() {
        assertInvalid("https:///path-only", "URL must include a host.");
    }

    @Test
    void acceptsExactlyMaxLength() {
        String url = "https://example.com/" + "a".repeat(LongUrlValidator.MAX_LENGTH - 20);
        assertThatCode(() -> validator.validate(url)).doesNotThrowAnyException();
    }

    @Test
    void rejectsOverMaxLength() {
        String url = "https://example.com/" + "a".repeat(LongUrlValidator.MAX_LENGTH - 19);
        assertInvalid(url, "URL must be at most 2048 characters.");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "https://sho.rt/abc1234",
            "http://sho.rt/abc1234",
            "https://SHO.RT/abc1234",
            "https://sho.rt./abc1234",
            "https://sho.rt:8443/abc1234"
    })
    void rejectsUrlsPointingToThisService(String url) {
        assertInvalid(url, "URL must not point to this service.");
    }

    private void assertInvalid(String url, String detail) {
        assertThatThrownBy(() -> validator.validate(url))
                .isInstanceOf(InvalidUrlException.class)
                .hasMessage(detail);
    }
}
