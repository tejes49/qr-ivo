package io.github.tejes49.qrivo.payments;

import io.github.tejes49.qrivo.core.QrIvoException;
import io.github.tejes49.qrivo.core.UpiLinkBuilder;
import io.github.tejes49.qrivo.core.UpiValidator;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * One request for money for one order. Immutable: {@link PaymentService} creates it and stores a new
 * copy for every change.
 *
 * <p>The constructor is for {@link PaymentStore} implementations that load a request. It rejects
 * impossible combinations, e.g. {@code PAID} without a confirmation.
 *
 * @param id           random, unguessable ID, safe to use in a URL
 * @param orderId      the app's order ID
 * @param payeeId      ID of the payee who gets the money, never a UPI ID
 * @param amount       requested amount in rupees, always with 2 decimal places
 * @param currency     always {@code INR}
 * @param reference    the transaction ref ({@code tr}) sent in the link
 * @param note         the app's own note, or {@code null}. The link shows it, shortened if needed,
 *                     followed by the reference
 * @param gatewayQr    the gateway's QR code for this request, or {@code null} if it is paid with the
 *                     link from {@link PaymentService}
 * @param status       current status
 * @param createdAt    when it was created
 * @param expiresAt    last moment a payment is accepted automatically
 * @param paidAt       when qr-ivo recorded it as paid; set only if {@code PAID}
 * @param confirmation why it counts as paid; set only if {@code PAID}
 * @param reviews      payments that need a person to look at them, oldest first. A {@code PAID} or
 *                     {@code CANCELLED} request can have some too, e.g. after a double payment
 * @param notifiedAt   when every {@link PaymentListener} had handled the latest change without an
 *                     error; {@code null} until then, and for changes without an event (a new or
 *                     cancelled request)
 * @param pendingNotification events still to deliver, or {@code null} if there are none
 * @param version      starts at 0 and goes up by 1 with every change
 */
public record PaymentRequest(
        String id,
        String orderId,
        String payeeId,
        BigDecimal amount,
        String currency,
        String reference,
        String note,
        GatewayQr gatewayQr,
        PaymentStatus status,
        Instant createdAt,
        Instant expiresAt,
        Instant paidAt,
        PaymentConfirmation confirmation,
        List<PaymentReview> reviews,
        Instant notifiedAt,
        PendingNotification pendingNotification,
        long version) {

    private static final Pattern ID_PATTERN = Pattern.compile("^[A-Za-z0-9_-]{1,64}$");

    /**
     * Checks every field and that the fields fit the status.
     *
     * @throws QrIvoException listing every problem found
     */
    public PaymentRequest {
        reviews = reviews == null ? List.of() : List.copyOf(reviews);
        note = note == null || note.isBlank() ? null : note.strip();
        List<String> errors = new ArrayList<>();
        if (id == null || !ID_PATTERN.matcher(id).matches()) {
            errors.add("Payment ID must be 1-64 letters, digits, '-' or '_'");
        }
        Checks.orderId(orderId, errors);
        errors.addAll(UpiValidator.payeeIdErrors(payeeId));
        boolean amountOk = Checks.amount("Amount", amount, errors);
        if (!UpiLinkBuilder.CURRENCY.equals(currency)) {
            errors.add("Currency must be " + UpiLinkBuilder.CURRENCY);
        }
        if (reference == null || !ReferenceGenerator.REFERENCE_PATTERN.matcher(reference).matches()) {
            errors.add("Reference must be 1-" + UpiValidator.MAX_REF_LENGTH + " letters or digits");
        }
        Checks.appNote(note, errors);
        Checks.notNull("Status", status, errors);
        Checks.notNull("Creation time", createdAt, errors);
        Checks.notNull("Expiry time", expiresAt, errors);
        if (createdAt != null && expiresAt != null && !expiresAt.isAfter(createdAt)) {
            errors.add("Expiry time must be after the creation time");
        }
        boolean paid = status == PaymentStatus.PAID;
        if (paid != (paidAt != null) || paid != (confirmation != null)) {
            errors.add("Paid time and confirmation must be set if the payment is PAID, and only then");
        }
        if (status == PaymentStatus.NEEDS_REVIEW && reviews.isEmpty()) {
            errors.add("A payment that is NEEDS_REVIEW must have a review");
        }
        if ((status == PaymentStatus.PENDING || status == PaymentStatus.EXPIRED) && !reviews.isEmpty()) {
            errors.add("A payment that is " + status + " must not have reviews");
        }
        if (notifiedAt != null && (pendingNotification != null || status == PaymentStatus.PENDING)) {
            errors.add("Notified time must not be set while events are pending or the payment is PENDING");
        }
        if (pendingNotification != null && !fits(pendingNotification.events(), status, reviews)) {
            errors.add("Pending events " + pendingNotification.events() + " don't fit a payment that is "
                    + status + " with " + reviews.size() + " reviews");
        }
        if (version < 0) {
            errors.add("Version must not be negative");
        }
        Checks.throwIfAny("Invalid payment request", errors);
        if (amountOk) {
            amount = amount.setScale(2);
        }
    }

    private static boolean fits(Set<PaymentEvent> events, PaymentStatus status, List<PaymentReview> reviews) {
        return events.stream().allMatch(event -> switch (event) {
            case PAID -> status == PaymentStatus.PAID;
            case EXPIRED -> status == PaymentStatus.EXPIRED;
            case NEEDS_REVIEW -> !reviews.isEmpty();
        });
    }

    static PaymentRequest pending(String id, String orderId, String payeeId, BigDecimal amount,
                                  String reference, String note, Instant createdAt, Instant expiresAt) {
        return new PaymentRequest(id, orderId, payeeId, amount, UpiLinkBuilder.CURRENCY, reference, note, null,
                PaymentStatus.PENDING, createdAt, expiresAt, null, null, List.of(), null, null, 0);
    }

    /**
     * Tells whether the time to pay is over, whatever the status is.
     *
     * @param now the current time
     * @return {@code true} if {@code now} is after {@link #expiresAt()}
     */
    public boolean isOverdue(Instant now) {
        return now.isAfter(expiresAt);
    }

    /** Whether this payment was already recorded, as the confirmation or for review. */
    boolean hasPayment(String externalId) {
        return (confirmation != null && externalId.equals(confirmation.externalId()))
                || reviews.stream().anyMatch(r -> r.externalId().equals(externalId));
    }

    PaymentRequest withGatewayQr(GatewayQr qr) {
        return new PaymentRequest(id, orderId, payeeId, amount, currency, reference, note, qr, status,
                createdAt, expiresAt, paidAt, confirmation, reviews, notifiedAt, pendingNotification,
                version + 1);
    }

    PaymentRequest paid(PaymentConfirmation by, Instant at, Instant retryAt) {
        return moveTo(PaymentStatus.PAID, at, by, reviews, first(PaymentEvent.PAID, retryAt));
    }

    PaymentRequest expired(Instant retryAt) {
        return moveTo(PaymentStatus.EXPIRED, null, null, reviews, first(PaymentEvent.EXPIRED, retryAt));
    }

    PaymentRequest cancelled() {
        return moveTo(PaymentStatus.CANCELLED, null, null, reviews, null);
    }

    /**
     * Adds a payment to review. PENDING and EXPIRED become NEEDS_REVIEW; a final status stays, so
     * an order that was paid never turns back into an unpaid one.
     */
    PaymentRequest withReview(PaymentReview review, Instant retryAt) {
        List<PaymentReview> all = new ArrayList<>(reviews);
        all.add(review);
        if (!status.isFinal() && status != PaymentStatus.NEEDS_REVIEW) {
            return moveTo(PaymentStatus.NEEDS_REVIEW, null, null, all,
                    first(PaymentEvent.NEEDS_REVIEW, retryAt));
        }
        // The status stays, so an undelivered event, e.g. PAID, is still true and still owed.
        Set<PaymentEvent> events = EnumSet.of(PaymentEvent.NEEDS_REVIEW);
        if (pendingNotification != null) {
            events.addAll(pendingNotification.events());
        }
        return copy(status, paidAt, confirmation, all, null, new PendingNotification(events, 1, retryAt));
    }

    /** Counts one more delivery attempt. */
    PaymentRequest nextAttempt(Instant retryAt) {
        return copy(status, paidAt, confirmation, reviews, null, new PendingNotification(
                pendingNotification.events(), pendingNotification.attempts() + 1, retryAt));
    }

    /**
     * Removes the events that listeners handled, given the state they were shown. Returns
     * {@code this} if nothing changes. A review they haven't seen yet stays pending.
     */
    PaymentRequest delivered(Set<PaymentEvent> events, PaymentRequest shown, Instant at) {
        if (pendingNotification == null || status != shown.status) {
            return this;
        }
        Set<PaymentEvent> left = EnumSet.copyOf(pendingNotification.events());
        for (PaymentEvent event : events) {
            if (event != PaymentEvent.NEEDS_REVIEW || reviews.size() == shown.reviews.size()) {
                left.remove(event);
            }
        }
        if (left.size() == pendingNotification.events().size()) {
            return this;
        }
        return left.isEmpty()
                ? copy(status, paidAt, confirmation, reviews, at, null)
                : copy(status, paidAt, confirmation, reviews, null, new PendingNotification(left,
                        pendingNotification.attempts(), pendingNotification.nextAttemptAt()));
    }

    private static PendingNotification first(PaymentEvent event, Instant retryAt) {
        return new PendingNotification(Set.of(event), 1, retryAt);
    }

    private PaymentRequest moveTo(PaymentStatus next, Instant newPaidAt, PaymentConfirmation by,
                                  List<PaymentReview> newReviews, PendingNotification pending) {
        status.requireCanBecome(next);
        return copy(next, newPaidAt, by, newReviews, null, pending);
    }

    private PaymentRequest copy(PaymentStatus newStatus, Instant newPaidAt, PaymentConfirmation by,
                                List<PaymentReview> newReviews, Instant newNotifiedAt,
                                PendingNotification pending) {
        return new PaymentRequest(id, orderId, payeeId, amount, currency, reference, note, gatewayQr, newStatus,
                createdAt, expiresAt, newPaidAt, by, newReviews, newNotifiedAt, pending, version + 1);
    }
}
