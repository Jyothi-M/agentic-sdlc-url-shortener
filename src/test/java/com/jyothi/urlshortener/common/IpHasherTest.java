package com.jyothi.urlshortener.common;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class IpHasherTest {

    private final IpHasher hasher = new IpHasher(new IpHashProperties("test-secret"));

    @Test
    void matchesRfc4231TestVector() {
        // RFC 4231, test case 2: HMAC-SHA256(key "Jefe", "what do ya want for nothing?")
        IpHasher rfcHasher = new IpHasher(new IpHashProperties("Jefe"));

        assertThat(rfcHasher.hash("what do ya want for nothing?"))
                .isEqualTo("5bdcc146bf60754e6a042426089575c75a003f089d2739839dec58b964ec3843");
    }

    @ParameterizedTest
    @ValueSource(strings = {"203.0.113.7", "2001:db8::1"})
    void producesLowercaseHexWithoutTheRawIp(String ip) {
        String hash = hasher.hash(ip);

        assertThat(hash).matches("[0-9a-f]{64}").doesNotContain(ip);
    }

    @Test
    void isDeterministic() {
        assertThat(hasher.hash("203.0.113.7")).isEqualTo(hasher.hash("203.0.113.7"));
    }

    @Test
    void differentIpsGiveDifferentHashes() {
        assertThat(hasher.hash("203.0.113.7")).isNotEqualTo(hasher.hash("203.0.113.8"));
    }

    @Test
    void secretChangesTheHash() {
        IpHasher otherSecret = new IpHasher(new IpHashProperties("another-secret"));

        assertThat(otherSecret.hash("203.0.113.7")).isNotEqualTo(hasher.hash("203.0.113.7"));
    }

    @Test
    void ignoresSurroundingWhitespace() {
        assertThat(hasher.hash(" 203.0.113.7 ")).isEqualTo(hasher.hash("203.0.113.7"));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"  "})
    void unknownIpHashesToNull(String ip) {
        assertThat(hasher.hash(ip)).isNull();
    }
}
