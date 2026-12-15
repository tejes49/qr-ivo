package io.github.tejes49.qrivo.payments;

/**
 * Gets told when a payment changes, e.g. to mark the order as paid. Each method is called only after
 * the change was stored. A webhook that repeats the same payment causes no new call.
 *
 * <p><b>Listeners must be idempotent:</b> the same call can come more than once, so "mark order 123 as
 * paid" is fine, but "add 1 to the sales count" is not unless you check that you haven't done it yet.
 * If any listener throws, or the server stops before all have returned, the change stays and
 * {@link PaymentService#redeliverPending} calls <b>every</b> listener again later, also those that
 * had succeeded. Throw if you could not do your work; don't hide the error.
 *
 * <p>If the status moves on before an event was delivered, only the newer event is delivered. For
 * example, a late payment can bring {@code onNeedsReview} without {@code onExpired} before it.
 *
 * <p>Listeners run on the thread that made the change, so keep them quick: a call that takes longer
 * than the first retry delay may overlap with its own repeat. They must be thread-safe.
 */
public interface PaymentListener {

    /**
     * The payment was confirmed.
     *
     * @param payment the stored request, now {@code PAID}
     */
    default void onPaid(PaymentRequest payment) {
    }

    /**
     * The time to pay ran out.
     *
     * @param payment the stored request, now {@code EXPIRED}
     */
    default void onExpired(PaymentRequest payment) {
    }

    /**
     * Money arrived that a person must look at. {@link PaymentRequest#reviews()} says why. One call
     * can cover several new reviews, so look at all of them, not only the newest.
     *
     * <p><b>Check the status:</b> it is usually {@code NEEDS_REVIEW}, but stays {@code PAID} after a
     * second payment and {@code CANCELLED} after a payment for a cancelled request. Those two
     * usually mean a refund, not an unpaid order.
     *
     * @param payment the stored request
     */
    default void onNeedsReview(PaymentRequest payment) {
    }
}
