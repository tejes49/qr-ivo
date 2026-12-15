package io.github.tejes49.qrivo.razorpay;

/**
 * Razorpay refused a request, could not be reached, or sent something unexpected. The message never
 * contains the API key secret.
 */
public class RazorpayException extends RuntimeException {

    /** Serialization version. */
    private static final long serialVersionUID = 1L;

    /** HTTP status, or 0. */
    private final int statusCode;

    /** Razorpay's error code, or {@code null}. */
    private final String code;

    /** Razorpay's description, or {@code null}. */
    private final String description;

    /**
     * Creates an exception for an error response.
     *
     * @param statusCode  the HTTP status
     * @param code        Razorpay's error code, or {@code null}
     * @param description Razorpay's description, or {@code null}
     */
    public RazorpayException(int statusCode, String code, String description) {
        super("Razorpay answered with status " + statusCode + (code != null ? ", " + code : "")
                + (description != null ? ": " + description : ""));
        this.statusCode = statusCode;
        this.code = code;
        this.description = description;
    }

    /**
     * Creates an exception for a problem without an error response.
     *
     * @param message what went wrong
     * @param cause   the cause, or {@code null}
     */
    public RazorpayException(String message, Throwable cause) {
        super(message, cause);
        this.statusCode = 0;
        this.code = null;
        this.description = null;
    }

    /**
     * Returns the HTTP status.
     *
     * @return the status, or 0 if there was no usable response
     */
    public int getStatusCode() {
        return statusCode;
    }

    /**
     * Returns Razorpay's error code.
     *
     * @return e.g. {@code BAD_REQUEST_ERROR}, or {@code null}
     */
    public String getCode() {
        return code;
    }

    /**
     * Returns Razorpay's description of the error.
     *
     * @return the description, or {@code null}
     */
    public String getDescription() {
        return description;
    }
}
