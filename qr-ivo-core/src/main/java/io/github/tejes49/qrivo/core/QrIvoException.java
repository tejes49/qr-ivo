package io.github.tejes49.qrivo.core;

import java.util.List;

/**
 * The single exception type thrown by qr-ivo when input is invalid.
 *
 * <p>When several things are wrong at once, all of them are reported together:
 * {@link #getErrors()} returns each problem separately, and {@link #getMessage()}
 * joins them into one human-readable message.
 */
public class QrIvoException extends IllegalArgumentException {

    /** Serialization version. */
    private static final long serialVersionUID = 1L;

    /** Every problem found, in the order checked. */
    private final List<String> errors;

    /**
     * Creates an exception for a single problem.
     *
     * @param message what was wrong and what is expected
     */
    public QrIvoException(String message) {
        this(List.of(message));
    }

    /**
     * Creates an exception reporting one or more problems.
     *
     * @param errors the problems found; must not be empty
     */
    public QrIvoException(List<String> errors) {
        this("Invalid UPI payment", errors, false);
    }

    /**
     * Creates an exception reporting one or more problems under a heading, e.g.
     * {@code "Invalid qr-ivo configuration: qr-ivo.payee-vpa: ..."}.
     *
     * @param heading what was being checked; prefixed to the message
     * @param errors  the problems found; must not be empty
     */
    public QrIvoException(String heading, List<String> errors) {
        this(heading, errors, true);
    }

    private QrIvoException(String heading, List<String> errors, boolean headingOnSingleError) {
        super(format(heading, errors, headingOnSingleError));
        this.errors = List.copyOf(errors);
    }

    /**
     * Returns every problem that was found, in the order they were checked.
     *
     * @return an unmodifiable, non-empty list of error messages
     */
    public List<String> getErrors() {
        return errors;
    }

    private static String format(String heading, List<String> errors, boolean headingOnSingleError) {
        if (errors == null || errors.isEmpty()) {
            throw new IllegalArgumentException("QrIvoException needs at least one error message");
        }
        if (errors.size() == 1) {
            return headingOnSingleError ? heading + ": " + errors.get(0) : errors.get(0);
        }
        return heading + " (" + errors.size() + " problems): " + String.join("; ", errors);
    }
}
