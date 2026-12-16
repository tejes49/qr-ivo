package io.github.tejes49.qrivo.spring.payments;

import io.github.tejes49.qrivo.payments.PaymentRequest;

/**
 * The time to pay a request ran out.
 *
 * <p>Published <b>at least once</b>, after the change was stored, on the thread that made it. Handle it with
 * a plain {@code @EventListener} that is idempotent, e.g. "mark order 123 as paid". If it throws, qr-ivo
 * publishes the event again later.
 *
 * <p><b>Don't use {@code @TransactionalEventListener} or {@code @Async}</b> for it: their failures never
 * reach qr-ivo, so a failed order update would not be tried again.
 *
 * @param payment the stored request, now {@code EXPIRED}
 */
public record QrIvoPaymentExpiredEvent(PaymentRequest payment) {
}
