package com.jyothi.urlshortener.link;

import java.security.SecureRandom;
import java.util.random.RandomGenerator;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Generates random base62 short codes ({@code [0-9A-Za-z]}).
 *
 * <p>Codes are random rather than sequential so they cannot be enumerated. Uniqueness is NOT
 * guaranteed here: the database constraint is the source of truth and {@link LinkService} retries.
 */
@Component
public class ShortCodeGenerator {

    static final String ALPHABET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz";

    private final int length;
    private final RandomGenerator random;

    @Autowired
    public ShortCodeGenerator(ShortCodeProperties properties) {
        this(properties.length(), new SecureRandom());
    }

    ShortCodeGenerator(int length, RandomGenerator random) {
        if (length < 1) {
            throw new IllegalArgumentException("Short code length must be positive, was " + length);
        }
        this.length = length;
        this.random = random;
    }

    public String generate() {
        char[] code = new char[length];
        for (int i = 0; i < length; i++) {
            code[i] = ALPHABET.charAt(random.nextInt(ALPHABET.length()));
        }
        return new String(code);
    }
}
