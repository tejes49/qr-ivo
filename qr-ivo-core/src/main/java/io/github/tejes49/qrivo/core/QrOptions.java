package io.github.tejes49.qrivo.core;

import java.util.ArrayList;
import java.util.List;

/**
 * How a QR code is drawn: size, quiet-zone margin and error-correction level. Immutable.
 *
 * <p>Defaults: size {@value #DEFAULT_SIZE} px, margin {@value #DEFAULT_MARGIN} modules,
 * error correction {@link ErrorCorrection#M M}.
 *
 * @param size            width and height of the image in pixels, from {@value #MIN_SIZE} to {@value #MAX_SIZE}
 * @param margin          quiet zone around the code, in modules, from {@value #MIN_MARGIN} to {@value #MAX_MARGIN}
 * @param errorCorrection how much damage the code can survive
 */
public record QrOptions(int size, int margin, ErrorCorrection errorCorrection) {

    /** Smallest allowed size in pixels. */
    public static final int MIN_SIZE = 100;

    /** Largest allowed size in pixels. */
    public static final int MAX_SIZE = 1000;

    /** Default size in pixels. */
    public static final int DEFAULT_SIZE = 300;

    /** Smallest allowed margin in modules. */
    public static final int MIN_MARGIN = 0;

    /** Largest allowed margin in modules. */
    public static final int MAX_MARGIN = 20;

    /** Default margin in modules. */
    public static final int DEFAULT_MARGIN = 2;

    /** QR error-correction level: higher survives more damage but makes a denser code. */
    public enum ErrorCorrection {
        /** Recovers about 7% damage. */
        L,
        /** Recovers about 15% damage. The default. */
        M,
        /** Recovers about 25% damage. */
        Q,
        /** Recovers about 30% damage. */
        H
    }

    /**
     * Checks every option and reports all problems together.
     *
     * @throws QrIvoException if size, margin or error correction is invalid
     */
    public QrOptions {
        List<String> errors = new ArrayList<>();
        if (size < MIN_SIZE || size > MAX_SIZE) {
            errors.add("QR size is " + size + " px; must be between " + MIN_SIZE + " and " + MAX_SIZE);
        }
        if (margin < MIN_MARGIN || margin > MAX_MARGIN) {
            errors.add("QR margin is " + margin + "; must be between " + MIN_MARGIN + " and " + MAX_MARGIN);
        }
        if (errorCorrection == null) {
            errors.add("QR error correction must not be null; use one of L, M, Q, H");
        }
        UpiValidator.throwIfAny(errors);
    }

    /**
     * Returns the default options: 300 px, margin 2, error correction M.
     *
     * @return the default options
     */
    public static QrOptions defaults() {
        return new QrOptions(DEFAULT_SIZE, DEFAULT_MARGIN, ErrorCorrection.M);
    }

    /**
     * Returns the default options with a different size.
     *
     * @param size width and height in pixels, from 100 to 1000
     * @return new options
     * @throws QrIvoException if the size is out of range
     */
    public static QrOptions ofSize(int size) {
        return defaults().withSize(size);
    }

    /**
     * Returns a copy with a different size.
     *
     * @param size width and height in pixels, from 100 to 1000
     * @return new options
     * @throws QrIvoException if the size is out of range
     */
    public QrOptions withSize(int size) {
        return new QrOptions(size, margin, errorCorrection);
    }

    /**
     * Returns a copy with a different margin.
     *
     * @param margin quiet zone in modules, from 0 to 20
     * @return new options
     * @throws QrIvoException if the margin is out of range
     */
    public QrOptions withMargin(int margin) {
        return new QrOptions(size, margin, errorCorrection);
    }

    /**
     * Returns a copy with a different error-correction level.
     *
     * @param errorCorrection the level to use
     * @return new options
     * @throws QrIvoException if {@code errorCorrection} is null
     */
    public QrOptions withErrorCorrection(ErrorCorrection errorCorrection) {
        return new QrOptions(size, margin, errorCorrection);
    }
}
