package io.github.tejes49.qrivo.spring.payments;

import io.github.tejes49.qrivo.payments.PaymentRequest;

/**
 * Money arrived that a person must look at. {@link PaymentRequest#reviews()} says why. The status
 * is usually {@code NEEDS_REVIEW}, but stays {@code PAID} after a second payment and {@code CANCELLED} after a
 * payment for a cancelled request: those usually mean a refund.
 *
 * <p>Published <b>at least once</b>, after the change was stored, on the thread that made it. Handle it with
 * a plain {@code @EventListener} that is idempotent, e.g. "mark order 123 as paid". If it throws, qr-ivo
 * publishes the event again later.
 *
 * <p><b>Don't use {@code @TransactionalEventListener} or {@code @Async}</b> for it: their failures never
 * reach qr-ivo, so a failed order update would not be tried again.
 *
 * @param payment the stored request
 */
public record QrIvoPaymentNeedsReviewEvent(PaymentRequest payment) {
}
