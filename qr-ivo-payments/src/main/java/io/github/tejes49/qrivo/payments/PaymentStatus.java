package io.github.tejes49.qrivo.payments;

import io.github.tejes49.qrivo.core.QrIvoException;

/**
 * Where a {@link PaymentRequest} is in its life.
 *
 * <pre>
 * PENDING      → PAID, EXPIRED, CANCELLED, NEEDS_REVIEW
 * EXPIRED      → NEEDS_REVIEW
 * NEEDS_REVIEW → PAID, CANCELLED
 * PAID, CANCELLED: final
 * </pre>
 */
public enum PaymentStatus {

    /** Waiting for the customer to pay. */
    PENDING,

    /** Confirmed by a verified source. Final. */
    PAID,

    /** Not paid in time. A payment that still arrives moves it to {@link #NEEDS_REVIEW}. */
    EXPIRED,

    /** Cancelled by the app. Final. */
    CANCELLED,

    /** Money arrived but something is off, e.g. the wrong amount. A person must decide. */
    NEEDS_REVIEW;

    /**
     * Tells whether a request may move from this status to another.
     *
     * @param next the new status
     * @return {@code true} if the move is allowed; staying in the same status is not a move
     */
    public boolean canBecome(PaymentStatus next) {
        return switch (this) {
            case PENDING -> next == PAID || next == EXPIRED || next == CANCELLED || next == NEEDS_REVIEW;
            case EXPIRED -> next == NEEDS_REVIEW;
            case NEEDS_REVIEW -> next == PAID || next == CANCELLED;
            case PAID, CANCELLED -> false;
        };
    }

    /**
     * Tells whether this status can never change again.
     *
     * @return {@code true} for {@link #PAID} and {@link #CANCELLED}
     */
    public boolean isFinal() {
        return this == PAID || this == CANCELLED;
    }

    void requireCanBecome(PaymentStatus next) {
        if (!canBecome(next)) {
            throw new QrIvoException("A payment that is " + this + " can't become " + next);
        }
    }
}
