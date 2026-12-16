package io.github.tejes49.qrivo.payments;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Keeps payment requests. Implement it to use your own database.
 *
 * <p>Implementations must be thread-safe. {@link #save} and {@link #transition} must be atomic, also
 * between several servers: they are what stops a payment from being processed twice. The find methods
 * must return the latest stored state, because {@link PaymentService} reads again after losing a race.
 */
public interface PaymentStore {

    /**
     * Stores a new request, unless its ID or reference is taken or its order already has a
     * {@code PENDING} request.
     *
     * @param request the new request
     * @return {@code true} if stored, {@code false} if it clashes with a stored request
     */
    boolean save(PaymentRequest request);

    /**
     * Finds a request by its ID.
     *
     * @param id the payment ID
     * @return the request, or empty if there is none
     */
    Optional<PaymentRequest> findById(String id);

    /**
     * Finds a request by the reference in its link.
     *
     * @param reference the reference, exactly as generated
     * @return the request, or empty if there is none
     */
    Optional<PaymentRequest> findByReference(String reference);

    /**
     * Finds every request for an order.
     *
     * @param orderId the app's order ID
     * @return the requests, oldest first; empty if there are none
     */
    List<PaymentRequest> findByOrderId(String orderId);

    /**
     * Finds requests that are still {@code PENDING} although their time is over.
     *
     * @param instant usually the current time
     * @return the requests whose {@code expiresAt} is before {@code instant}
     */
    List<PaymentRequest> findPendingExpiredBefore(Instant instant);

    /**
     * Finds requests whose listeners must be called again.
     *
     * @param instant usually the current time
     * @return the requests, in any status, with a {@code pendingNotification} whose
     *         {@code nextAttemptAt} is set and not after {@code instant}
     */
    List<PaymentRequest> findNotificationsDue(Instant instant);

    /**
     * Finds the {@code PENDING} requests that have a gateway QR code, so the gateway can be asked
     * whether they were paid in case a webhook was missed.
     *
     * @return the requests, in any order
     */
    List<PaymentRequest> findPendingWithGatewayQr();

    /**
     * Replaces a request, but only if nobody changed it in the meantime (compare-and-set). In SQL:
     * {@code UPDATE ... WHERE id = ? AND status = ? AND version = ?}, and {@code true} if one row
     * changed.
     *
     * <p>Store every field of {@code updated}. The status may stay the same: a second payment for a
     * {@code PAID} request only adds a review, and a delivered event only sets {@code notifiedAt}.
     *
     * @param id              the payment ID
     * @param expectedStatus  status the stored request must still have
     * @param expectedVersion version the stored request must still have
     * @param updated         the new state, with the next version
     * @return {@code true} if replaced, {@code false} if it was changed or does not exist
     */
    boolean transition(String id, PaymentStatus expectedStatus, long expectedVersion,
                       PaymentRequest updated);
}
