package io.github.tejes49.qrivo.spring.payments;

import io.github.tejes49.qrivo.payments.PaymentListener;
import io.github.tejes49.qrivo.payments.PaymentRequest;
import org.springframework.context.ApplicationEventPublisher;

import java.util.Objects;

/**
 * Turns {@link PaymentListener} calls into Spring events. An exception from an {@code @EventListener}
 * comes back through {@code publishEvent}, so the payment service sees it and tries again later.
 */
final class SpringEventPaymentListener implements PaymentListener {

    private final ApplicationEventPublisher publisher;

    SpringEventPaymentListener(ApplicationEventPublisher publisher) {
        this.publisher = Objects.requireNonNull(publisher, "publisher");
    }

    @Override
    public void onPaid(PaymentRequest payment) {
        publisher.publishEvent(new QrIvoPaymentPaidEvent(payment));
    }

    @Override
    public void onExpired(PaymentRequest payment) {
        publisher.publishEvent(new QrIvoPaymentExpiredEvent(payment));
    }

    @Override
    public void onNeedsReview(PaymentRequest payment) {
        publisher.publishEvent(new QrIvoPaymentNeedsReviewEvent(payment));
    }
}
