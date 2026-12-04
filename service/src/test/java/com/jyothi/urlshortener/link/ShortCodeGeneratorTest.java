package com.jyothi.urlshortener.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.security.SecureRandom;
import java.util.HashSet;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ShortCodeGeneratorTest {

    @Test
    void alphabetIsBase62() {
        assertThat(ShortCodeGenerator.ALPHABET).hasSize(62);
        assertThat(ShortCodeGenerator.ALPHABET.chars().distinct().count()).isEqualTo(62);
    }

    @Test
    void generatesSevenCharBase62CodeFromProperties() {
        ShortCodeGenerator generator = new ShortCodeGenerator(new ShortCodeProperties(7, 3));

        assertThat(generator.generate()).matches("[0-9A-Za-z]{7}");
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 5, 12, 32})
    void lengthIsConfigurable(int length) {
        ShortCodeGenerator generator = new ShortCodeGenerator(length, new SecureRandom());

        assertThat(generator.generate()).hasSize(length).matches("[0-9A-Za-z]+");
    }

    @Test
    void codesAreRandomNotRepeated() {
        ShortCodeGenerator generator = new ShortCodeGenerator(7, new SecureRandom());
        Set<String> codes = new HashSet<>();
        for (int i = 0; i < 10_000; i++) {
            codes.add(generator.generate());
        }
        // 10k draws from 62^7 values: a repeat is astronomically unlikely.
        assertThat(codes).hasSize(10_000);
    }

    @Test
    void everyAlphabetCharacterCanAppear() {
        ShortCodeGenerator generator = new ShortCodeGenerator(62, new Random(42));
        Set<Character> seen = new HashSet<>();
        for (int i = 0; i < 200; i++) {
            generator.generate().chars().forEach(c -> seen.add((char) c));
        }
        assertThat(seen).hasSize(62);
    }

    @Test
    void mapsRandomIndexesToAlphabet() {
        ShortCodeGenerator generator = new ShortCodeGenerator(3, new Random() {
            private int next;

            @Override
            public int nextInt(int bound) {
                return new int[] {0, 10, 61}[next++];
            }
        });

        assertThat(generator.generate()).isEqualTo("0Az");
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    void rejectsNonPositiveLength(int length) {
        assertThatThrownBy(() -> new ShortCodeGenerator(length, new SecureRandom()))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
