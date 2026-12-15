package io.github.tejes49.qrivo.payments;

import io.github.tejes49.qrivo.core.QrIvoException;
import io.github.tejes49.qrivo.core.UpiValidator;

import java.security.SecureRandom;
import java.util.regex.Pattern;

/**
 * Makes random payment references such as {@code BK7Q2M9X4T0HV3C8RJ5N6W}: an optional prefix and
 * random Crockford Base32 characters (no I, L, O or U, so they're hard to misread). Thread-safe.
 */
public final class ReferenceGenerator {

    /** Random characters by default, and the fewest allowed: 20 × 5 bits = 100 bits. */
    public static final int DEFAULT_RANDOM_LENGTH = 20;

    static final Pattern REFERENCE_PATTERN =
            Pattern.compile("^[A-Za-z0-9]{1," + UpiValidator.MAX_REF_LENGTH + "}$");

    private static final char[] CROCKFORD = "0123456789ABCDEFGHJKMNPQRSTVWXYZ".toCharArray();
    private static final Pattern PREFIX_PATTERN = Pattern.compile("^[A-Za-z0-9]*$");
    private static final SecureRandom RANDOM = new SecureRandom();

    private final String prefix;
    private final int randomLength;

    /** Creates a generator without a prefix. */
    public ReferenceGenerator() {
        this("");
    }

    /**
     * Creates a generator with {@link #DEFAULT_RANDOM_LENGTH} random characters.
     *
     * @param prefix letters and digits put in front, e.g. {@code BK}; may be empty
     * @throws QrIvoException if the prefix has other characters or is too long
     */
    public ReferenceGenerator(String prefix) {
        this(prefix, DEFAULT_RANDOM_LENGTH);
    }

    /**
     * Creates a generator.
     *
     * @param prefix       letters and digits put in front, e.g. {@code BK}; may be empty
     * @param randomLength number of random characters, at least {@link #DEFAULT_RANDOM_LENGTH}
     * @throws QrIvoException if the prefix has other characters, there are too few random
     *                        characters, or the reference would be longer than
     *                        {@link UpiValidator#MAX_REF_LENGTH}
     */
    public ReferenceGenerator(String prefix, int randomLength) {
        if (prefix == null || !PREFIX_PATTERN.matcher(prefix).matches()) {
            throw new QrIvoException("Reference prefix may contain only letters and digits");
        }
        if (randomLength < DEFAULT_RANDOM_LENGTH) {
            throw new QrIvoException("Reference needs at least " + DEFAULT_RANDOM_LENGTH
                    + " random characters, but got " + randomLength);
        }
        if (randomLength > UpiValidator.MAX_REF_LENGTH - prefix.length()) {
            throw new QrIvoException("Reference would be too long: a prefix of " + prefix.length()
                    + " and " + randomLength + " random characters; max is "
                    + UpiValidator.MAX_REF_LENGTH + " in total");
        }
        this.prefix = prefix;
        this.randomLength = randomLength;
    }

    /**
     * Makes a new reference.
     *
     * @return letters and digits only, always {@link #length()} characters
     */
    public String next() {
        return prefix + random(randomLength);
    }

    /**
     * Returns how long every reference is.
     *
     * @return prefix and random characters together
     */
    public int length() {
        return prefix.length() + randomLength;
    }

    static String random(int length) {
        byte[] bytes = new byte[length];
        RANDOM.nextBytes(bytes);
        char[] chars = new char[length];
        for (int i = 0; i < length; i++) {
            chars[i] = CROCKFORD[bytes[i] & 31];
        }
        return new String(chars);
    }
}
