package io.github.tejes49.qrivo.payments;

/**
 * A verified source that can say money arrived. A browser, or a customer saying "I paid", is never
 * one.
 */
public enum PaymentSource {

    /** A gateway webhook whose signature was checked. */
    GATEWAY_WEBHOOK,

    /** A payment your server fetched from the gateway's API. */
    GATEWAY_API,

    /** A credit line in a bank statement. */
    BANK_STATEMENT,

    /** A person, through {@link PaymentService#confirmManually(String, String)}. */
    ADMIN
}
