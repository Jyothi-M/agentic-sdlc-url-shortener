package com.jyothi.urlshortener.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ShortUrlsTest {

    @ParameterizedTest(name = "{0} + {1} -> {2}")
    @CsvSource({
            "http://localhost:8080,       Ab3dE9x, http://localhost:8080/Ab3dE9x",
            "http://localhost:8080/,      Ab3dE9x, http://localhost:8080/Ab3dE9x",
            "https://sho.rt/l,            Ab3dE9x, https://sho.rt/l/Ab3dE9x",
            "https://sho.rt/l/,           Ab3dE9x, https://sho.rt/l/Ab3dE9x"
    })
    void joinsBaseAndCodeWithExactlyOneSlash(String base, String code, String expected) {
        assertThat(ShortUrls.of(URI.create(base), code)).isEqualTo(expected);
    }

    @Test
    void linkResponseUsesTheSameShortUrl() {
        URI base = URI.create("https://sho.rt/");
        Link link = new Link("Ab3dE9x", "https://example.com/x", Instant.now());

        assertThat(LinkResponse.from(link, base).shortUrl()).isEqualTo(ShortUrls.of(base, "Ab3dE9x"));
    }
}
