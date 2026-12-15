package io.github.tejes49.qrivo.payments;

/** Something a {@link PaymentListener} is told about. */
public enum PaymentEvent {

    /** Calls {@link PaymentListener#onPaid}. */
    PAID,

    /** Calls {@link PaymentListener#onExpired}. */
    EXPIRED,

    /** Calls {@link PaymentListener#onNeedsReview}. */
    NEEDS_REVIEW;

    void send(PaymentListener listener, PaymentRequest payment) {
        switch (this) {
            case PAID -> listener.onPaid(payment);
            case EXPIRED -> listener.onExpired(payment);
            case NEEDS_REVIEW -> listener.onNeedsReview(payment);
        }
    }
}
