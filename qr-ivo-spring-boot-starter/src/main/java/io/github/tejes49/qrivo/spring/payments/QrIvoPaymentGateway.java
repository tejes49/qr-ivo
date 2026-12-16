package io.github.tejes49.qrivo.spring.payments;

import io.github.tejes49.qrivo.payments.PaymentRequest;

/**
 * What {@link QrIvoPaymentScheduler} needs from a payment gateway. With {@code qr-ivo.razorpay.enabled=true}
 * the starter provides one for Razorpay.
 */
public interface QrIvoPaymentGateway {

    /**
     * Asks the gateway whether the request's QR code was paid, and records what it finds.
     *
     * @param request a request with a gateway QR code
     */
    void checkPayments(PaymentRequest request);

    /**
     * Closes the request's QR code at the gateway, if it is still open.
     *
     * @param request a request that can no longer be paid
     */
    void closeQr(PaymentRequest request);
}
