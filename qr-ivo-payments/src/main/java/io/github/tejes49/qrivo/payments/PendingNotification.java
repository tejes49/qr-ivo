package io.github.tejes49.qrivo.payments;

import io.github.tejes49.qrivo.core.QrIvoException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Events that not every {@link PaymentListener} has handled yet. Immutable. Stored together with the
 * change itself, so an event is not lost if the server stops before the listeners ran.
 *
 * @param events        the events still to deliver; never empty
 * @param attempts      how many deliveries were started, including the first one
 * @param nextAttemptAt when {@link PaymentService#redeliverPending} tries again, or {@code null} if
 *                      the last allowed attempt was already started
 */
public record PendingNotification(Set<PaymentEvent> events, int attempts, Instant nextAttemptAt) {

    /**
     * Checks every field.
     *
     * @throws QrIvoException listing every problem found
     */
    public PendingNotification {
        events = events == null ? Set.of() : Set.copyOf(events);
        List<String> errors = new ArrayList<>();
        if (events.isEmpty()) {
            errors.add("A pending notification needs at least one event");
        }
        if (attempts < 1) {
            errors.add("Attempts must be at least 1, but was " + attempts);
        }
        Checks.throwIfAny("Invalid pending notification", errors);
    }
}
