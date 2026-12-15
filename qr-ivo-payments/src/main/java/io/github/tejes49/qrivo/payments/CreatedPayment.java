package io.github.tejes49.qrivo.payments;

/**
 * A payment request and the UPI link that pays it.
 *
 * @param request the stored request
 * @param link    the {@code upi://pay} link; turn it into a QR code with
 *                {@link io.github.tejes49.qrivo.core.UpiQrGenerator}
 */
public record CreatedPayment(PaymentRequest request, String link) {
}
