package com.jyothi.urlshortener.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Locale;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class AliasValidatorTest {

    private static final String FORMAT_MESSAGE =
            "Alias may contain only letters, digits, '-' and '_', and must start and end with a letter or digit.";

    private final AliasValidator validator = new AliasValidator();

    @ParameterizedTest
    @ValueSource(strings = {
            "abc",
            "spring-sale",
            "a_b",
            "Promo2026",
            "a-_-b",
            "123",
            "apis",
            "admin1",
            "my-api",
            "v33",
            "health-check"
    })
    void acceptsValidAliases(String alias) {
        assertThatCode(() -> validator.validate(alias)).doesNotThrowAnyException();
    }

    @Test
    void acceptsExactlyMaxLength() {
        String alias = "a".repeat(AliasValidator.MAX_LENGTH);
        assertThatCode(() -> validator.validate(alias)).doesNotThrowAnyException();
    }

    @Test
    void acceptsExactlyMinLength() {
        assertThatCode(() -> validator.validate("a1Z")).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @EmptySource
    @ValueSource(strings = {"   ", "\t", " \n "})
    void rejectsBlank(String alias) {
        assertInvalid(alias, "Alias must not be blank.");
    }

    @ParameterizedTest
    @ValueSource(strings = {"a", "ab", "-a"})
    void rejectsTooShort(String alias) {
        assertInvalid(alias, "Alias must be 3-32 characters.");
    }

    @Test
    void rejectsOverMaxLength() {
        assertInvalid("a".repeat(AliasValidator.MAX_LENGTH + 1), "Alias must be 3-32 characters.");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "-abc",
            "_abc",
            "abc-",
            "abc_",
            "a.b",
            "a/b",
            "a b",
            "café",
            "a%20b",
            "a+b",
            "a@b",
            "abc?x",
            "ab#c",
            "ａｂｃ"   // full-width letters are not ASCII
    })
    void rejectsBadCharactersOrEdges(String alias) {
        assertInvalid(alias, FORMAT_MESSAGE);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "api", "API", "Api",
            "actuator", "ACTUATOR",
            "swagger-ui", "Swagger-UI",
            "swagger", "SWAGGER",
            "v3", "V3",
            "health", "Health",
            "error", "Error",
            "admin", "ADMIN", "aDmIn"
    })
    void rejectsReservedWordsIgnoringCase(String alias) {
        // v3/V3 are only 2 chars, so the length rule rejects them first; still a 400.
        assertThatThrownBy(() -> validator.validate(alias)).isInstanceOf(InvalidAliasException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"api", "ADMIN", "Swagger-UI", "Error", "actuator", "Health", "swagger"})
    void reservedMessageNamesTheAlias(String alias) {
        assertInvalid(alias, "Alias '" + alias + "' is reserved.");
    }

    @Test
    void reservedListIsExactlyTheAgreedWords() {
        assertThat(AliasValidator.RESERVED).containsExactlyInAnyOrder(
                "api", "actuator", "swagger-ui", "swagger", "v3", "health", "error", "admin");
    }

    @Test
    void reservedCheckDoesNotDependOnDefaultLocale() {
        Locale original = Locale.getDefault();
        try {
            // In Turkish, "ADMIN".toLowerCase() gives "admın" (dotless i), which would slip past the list.
            Locale.setDefault(Locale.forLanguageTag("tr-TR"));
            assertInvalid("ADMIN", "Alias 'ADMIN' is reserved.");
            assertInvalid("API", "Alias 'API' is reserved.");
            assertInvalid("SWAGGER-UI", "Alias 'SWAGGER-UI' is reserved.");
        } finally {
            Locale.setDefault(original);
        }
    }

    @Test
    void invalidAliasIs400ProblemWithTitle() {
        assertThatThrownBy(() -> validator.validate("ab"))
                .isInstanceOfSatisfying(InvalidAliasException.class, e -> {
                    assertThat(e.getStatusCode().value()).isEqualTo(400);
                    assertThat(e.getBody().getTitle()).isEqualTo("Invalid alias");
                    assertThat(e.getBody().getDetail()).isEqualTo("Alias must be 3-32 characters.");
                });
    }

    private void assertInvalid(String alias, String detail) {
        assertThatThrownBy(() -> validator.validate(alias))
                .isInstanceOf(InvalidAliasException.class)
                .hasMessage(detail);
    }
}
