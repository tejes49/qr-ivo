package io.github.tejes49.qrivo.payments;

import io.github.tejes49.qrivo.core.QrIvoException;

import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * Keeps payments in memory. <b>Only for tests and demos:</b> everything is lost on a restart, nothing
 * is ever removed, and several servers would not see each other's payments.
 */
public final class InMemoryPaymentStore implements PaymentStore {

    private static final System.Logger LOG = System.getLogger(InMemoryPaymentStore.class.getName());

    /** By ID, in the order they were saved. Guarded by {@code this}. */
    private final Map<String, PaymentRequest> payments = new LinkedHashMap<>();

    /** Creates an empty store and logs a warning that it is not for production. */
    public InMemoryPaymentStore() {
        LOG.log(System.Logger.Level.WARNING,
                "Payments are kept in memory and lost on restart: not for production");
    }

    @Override
    public synchronized boolean save(PaymentRequest request) {
        boolean clash = payments.values().stream().anyMatch(p -> p.id().equals(request.id())
                || p.reference().equals(request.reference())
                || (p.orderId().equals(request.orderId())
                    && p.status() == PaymentStatus.PENDING
                    && request.status() == PaymentStatus.PENDING));
        if (clash) {
            return false;
        }
        payments.put(request.id(), request);
        return true;
    }

    @Override
    public synchronized Optional<PaymentRequest> findById(String id) {
        return Optional.ofNullable(payments.get(id));
    }

    @Override
    public synchronized Optional<PaymentRequest> findByReference(String reference) {
        return payments.values().stream().filter(p -> p.reference().equals(reference)).findFirst();
    }

    @Override
    public List<PaymentRequest> findByOrderId(String orderId) {
        return all(p -> p.orderId().equals(orderId)).stream()
                .sorted(Comparator.comparing(PaymentRequest::createdAt))      // stable: ties keep the save order
                .toList();
    }

    @Override
    public List<PaymentRequest> findPendingExpiredBefore(Instant instant) {
        return all(p -> p.status() == PaymentStatus.PENDING && p.expiresAt().isBefore(instant));
    }

    @Override
    public List<PaymentRequest> findNotificationsDue(Instant instant) {
        return all(p -> p.pendingNotification() != null
                && p.pendingNotification().nextAttemptAt() != null
                && !p.pendingNotification().nextAttemptAt().isAfter(instant));
    }

    @Override
    public List<PaymentRequest> findPendingWithGatewayQr() {
        return all(p -> p.status() == PaymentStatus.PENDING && p.gatewayQr() != null);
    }

    private synchronized List<PaymentRequest> all(Predicate<PaymentRequest> filter) {
        return payments.values().stream().filter(filter).toList();
    }

    /**
     * {@inheritDoc}
     *
     * @throws QrIvoException if {@code updated} is another payment, skips a version, or makes a move
     *                        that {@link PaymentStatus} forbids
     */
    @Override
    public synchronized boolean transition(String id, PaymentStatus expectedStatus,
                                           long expectedVersion, PaymentRequest updated) {
        if (!updated.id().equals(id) || updated.version() != expectedVersion + 1) {
            throw new QrIvoException("The updated payment must have the same ID and the next version");
        }
        if (updated.status() != expectedStatus) {
            expectedStatus.requireCanBecome(updated.status());
        }
        PaymentRequest stored = payments.get(id);
        if (stored == null || stored.status() != expectedStatus || stored.version() != expectedVersion) {
            return false;
        }
        payments.put(id, updated);
        return true;
    }
}
