package io.github.tejes49.qrivo.payments;

import io.github.tejes49.qrivo.core.QrIvoException;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Money that arrived but could not be accepted automatically. Immutable. Kept on the request so a
 * person can check it and, if needed, refund it.
 *
 * @param reason     what is wrong
 * @param source     who reported the money
 * @param externalId the payment's ID at the source
 * @param paidAmount the amount that arrived, in rupees
 * @param recordedAt when qr-ivo was told about it
 */
public record PaymentReview(Reason reason, PaymentSource source, String externalId,
                            BigDecimal paidAmount, Instant recordedAt) {

    /** What is wrong with a payment that needs review. */
    public enum Reason {

        /** The amount differs from the requested amount. */
        AMOUNT_MISMATCH,

        /** It was reported after the request expired. The amount may differ too. */
        LATE_PAYMENT,

        /** The request already has another payment. The amount may differ too. */
        DUPLICATE_PAYMENT,

        /** The request was already cancelled. The amount may differ too. */
        PAID_AFTER_CANCEL
    }

    /**
     * Checks every field.
     *
     * @throws QrIvoException listing every problem found
     */
    public PaymentReview {
        List<String> errors = new ArrayList<>();
        Checks.notNull("Review reason", reason, errors);
        Checks.notNull("Payment source", source, errors);
        Checks.externalId(externalId, errors);
        boolean amountOk = Checks.amount("Paid amount", paidAmount, errors);
        Checks.notNull("Review time", recordedAt, errors);
        Checks.throwIfAny("Invalid payment review", errors);
        if (amountOk) {
            paidAmount = paidAmount.setScale(2);
        }
    }
}
