package com.jyothi.urlshortener.common;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.env.MockEnvironment;

class IpHashSecretGuardTest {

    private static final IpHashProperties DEFAULT_SECRET =
            new IpHashProperties(IpHashSecretGuard.DEV_DEFAULT_SECRET);

    @Test
    void rejectsDefaultSecretWithoutProfile() {
        assertThatThrownBy(() -> new IpHashSecretGuard(DEFAULT_SECRET, new MockEnvironment()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("IP_HASH_SECRET");
    }

    @ParameterizedTest
    @ValueSource(strings = {"prod", "staging", "default"})
    void rejectsDefaultSecretInOtherProfiles(String profile) {
        assertThatThrownBy(() -> new IpHashSecretGuard(DEFAULT_SECRET, withProfiles(profile)))
                .isInstanceOf(IllegalStateException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"local", "test"})
    void allowsDefaultSecretInDevProfiles(String profile) {
        assertThatCode(() -> new IpHashSecretGuard(DEFAULT_SECRET, withProfiles("prod", profile)))
                .doesNotThrowAnyException();
    }

    @Test
    void allowsCustomSecretWithoutProfile() {
        assertThatCode(() -> new IpHashSecretGuard(new IpHashProperties("a-real-secret"), new MockEnvironment()))
                .doesNotThrowAnyException();
    }

    @Test
    void defaultMatchesApplicationYml() throws Exception {
        String yml = new String(getClass().getResourceAsStream("/application.yml").readAllBytes());
        org.assertj.core.api.Assertions.assertThat(yml)
                .contains("${IP_HASH_SECRET:" + IpHashSecretGuard.DEV_DEFAULT_SECRET + "}");
    }

    private static MockEnvironment withProfiles(String... profiles) {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles(profiles);
        return env;
    }
}
