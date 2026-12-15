package io.github.tejes49.qrivo.payments;

import io.github.tejes49.qrivo.core.QrIvoException;

import java.util.ArrayList;
import java.util.List;

/**
 * Why a request is {@link PaymentStatus#PAID}. Immutable.
 *
 * @param source     who confirmed the payment
 * @param externalId the payment's ID at the source, e.g. a Razorpay payment ID; {@code null} for
 *                   {@link PaymentSource#ADMIN}
 * @param note       the admin's note; {@code null} for every other source
 */
public record PaymentConfirmation(PaymentSource source, String externalId, String note) {

    /**
     * Checks that an admin confirmation has a note, and any other one an external ID.
     *
     * @throws QrIvoException listing every problem found
     */
    public PaymentConfirmation {
        List<String> errors = new ArrayList<>();
        if (source == null) {
            errors.add("Payment source must not be null");
        } else if (source == PaymentSource.ADMIN) {
            Checks.text("Admin note", note, Checks.MAX_NOTE_LENGTH, errors);
            if (externalId != null) {
                errors.add("An admin confirmation must not have an external ID");
            }
        } else {
            Checks.externalId(externalId, errors);
            if (note != null) {
                errors.add("Only an admin confirmation may have a note");
            }
        }
        Checks.throwIfAny("Invalid payment confirmation", errors);
    }
}
