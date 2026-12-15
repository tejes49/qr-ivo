package io.github.tejes49.qrivo.payments;

import io.github.tejes49.qrivo.core.Payee;
import io.github.tejes49.qrivo.core.PayeeRegistry;
import io.github.tejes49.qrivo.core.QrIvoException;
import io.github.tejes49.qrivo.core.UpiLinkBuilder;
import io.github.tejes49.qrivo.core.UpiLinkSigner;
import io.github.tejes49.qrivo.core.UpiPayment;
import io.github.tejes49.qrivo.core.UpiValidator;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

/**
 * Creates payment requests and moves them through their {@link PaymentStatus}. Thread-safe.
 *
 * <p>qr-ivo can't see bank transfers. A request becomes {@code PAID} only when a
 * {@linkplain PaymentSource verified source} says so through {@link #markPaid}, or a person does
 * through {@link #confirmManually}. Never call either because a browser says the customer paid.
 *
 * <p>Every change is compare-and-set in the {@link PaymentStore}, so repeated or simultaneous
 * messages about the same payment count once.
 *
 * <p>Call {@link #expireOverdue} and {@link #redeliverPending} regularly, e.g. every minute.
 */
public final class PaymentService {

    /** How long a request can be paid by default. */
    public static final Duration DEFAULT_EXPIRY = Duration.ofMinutes(30);

    /** How often listeners are called for one event by default, including the first time. */
    public static final int DEFAULT_LISTENER_ATTEMPTS = 10;

    /** Default wait before listeners are called a second time. It doubles after every attempt. */
    public static final Duration DEFAULT_LISTENER_RETRY_DELAY = Duration.ofMinutes(1);

    private static final Duration MAX_LISTENER_RETRY_DELAY = Duration.ofHours(1);

    private static final Duration MAX_EXPIRY = Duration.ofDays(365);

    /** 26 × 5 = 130 random bits. */
    private static final int ID_LENGTH = 26;

    /** Each lost race means someone else made progress, so this is only reached if the store is broken. */
    private static final int MAX_ATTEMPTS = 500;

    private static final int ZERO_WIDTH_JOINER = 0x200D;

    private static final System.Logger LOG = System.getLogger(PaymentService.class.getName());

    private final PaymentStore store;
    private final PayeeRegistry payees;
    private final ReferenceGenerator references;
    private final UpiValidator.Limits limits;
    private final UpiLinkSigner signer;
    private final Duration expiry;
    private final Clock clock;
    private final List<PaymentListener> listeners;
    private final int listenerAttempts;
    private final Duration listenerRetryDelay;

    private PaymentService(Builder b) {
        this.store = b.store;
        this.payees = b.payees;
        this.references = b.references;
        this.limits = b.limits;
        this.signer = b.signer;
        this.expiry = b.expiry;
        this.clock = b.clock;
        this.listeners = List.copyOf(b.listeners);
        this.listenerAttempts = b.listenerAttempts;
        this.listenerRetryDelay = b.listenerRetryDelay;
    }

    /**
     * Starts building a service.
     *
     * @param store  where requests are kept
     * @param payees finds the payee of a request by ID
     * @return a new builder
     */
    public static Builder builder(PaymentStore store, PayeeRegistry payees) {
        return new Builder(store, payees);
    }

    /**
     * Creates a payment request without a note of your own; the payer sees the reference as the note.
     * See {@link #create(String, BigDecimal, String, String)}.
     *
     * @param orderId your order ID, up to 100 characters
     * @param amount  amount in rupees, from your own database
     * @param payeeId ID of the payee, never a UPI ID
     * @return the stored request and its link
     * @throws QrIvoException as described there
     */
    public CreatedPayment create(String orderId, BigDecimal amount, String payeeId) {
        return create(orderId, amount, payeeId, null);
    }

    /**
     * Creates a payment request for an order, or returns the order's {@code PENDING} one if it can
     * still be paid. Calling this again for the same order, e.g. on a page reload, is safe.
     *
     * <p><b>Take the amount from the order in your own database, never from the browser.</b>
     *
     * @param orderId your order ID, up to 100 characters
     * @param amount  amount in rupees
     * @param payeeId ID of the payee, never a UPI ID
     * @param note    shown to the payer in front of the reference, e.g. {@code Order 123}, or
     *                {@code null}. Up to 500 characters; the link shortens it to fit the note limit. A
     *                pending request that is returned again keeps its first note
     * @return the stored request and its link
     * @throws QrIvoException if the input is invalid, the payee is unknown, the order is already paid
     *                        or in review, or its pending request has another amount or payee (cancel
     *                        that one first)
     */
    public CreatedPayment create(String orderId, BigDecimal amount, String payeeId, String note) {
        List<String> errors = new ArrayList<>();
        Checks.orderId(orderId, errors);
        Checks.amount("Amount", amount, errors);
        errors.addAll(UpiValidator.payeeIdErrors(payeeId));
        Checks.appNote(note, errors);
        Checks.throwIfAny("Invalid payment request", errors);

        for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
            Instant now = now();
            Optional<PaymentRequest> open = openRequest(orderId);
            if (open.isPresent() && open.get().isOverdue(now)) {
                expire(open.get());
                continue;
            }
            if (open.isPresent()) {
                PaymentRequest existing = open.get();
                if (existing.amount().compareTo(amount) != 0 || !existing.payeeId().equals(payeeId)) {
                    throw new QrIvoException("Order '" + orderId + "' already has a pending payment of "
                            + existing.amount().toPlainString() + " to payee '" + existing.payeeId()
                            + "'; cancel it before asking for a different one");
                }
                return new CreatedPayment(existing, link(existing));
            }
            PaymentRequest request = PaymentRequest.pending(ReferenceGenerator.random(ID_LENGTH), orderId,
                    payeeId, amount, references.next(), note, now, now.plus(expiry));
            String link = link(request);    // before saving: a request without a valid link is useless
            if (store.save(request)) {
                return new CreatedPayment(request, link);
            }
        }
        throw gaveUp();
    }

    /** The order's PENDING request. Refuses if money may have arrived already. */
    private Optional<PaymentRequest> openRequest(String orderId) {
        PaymentRequest pending = null;
        for (PaymentRequest p : store.findByOrderId(orderId)) {
            switch (p.status()) {
                case PAID -> throw new QrIvoException("Order '" + orderId + "' is already paid");
                case NEEDS_REVIEW -> throw new QrIvoException("Order '" + orderId
                        + "' has a payment that needs review; confirm or cancel it first");
                case PENDING -> pending = p;
                case EXPIRED, CANCELLED -> { }
            }
        }
        return Optional.ofNullable(pending);
    }

    /**
     * Builds the UPI link of a request again. The reference is sent as the transaction ref and
     * at the end of the note, because bank statements often show only the note. The app's own note
     * comes before it and is shortened if both don't fit the note limit; the reference never is.
     *
     * @param request a stored request
     * @return the link, signed if a signer is set
     * @throws QrIvoException if the payee is no longer known or the link breaks the limits
     */
    public String link(PaymentRequest request) {
        Payee payee = payees.find(request.payeeId())
                .orElseThrow(() -> new QrIvoException("Unknown payee '" + request.payeeId() + "'"));
        UpiPayment payment = UpiPayment.builder()
                .payeeVpa(payee.vpa())
                .payeeName(payee.name())
                .merchantCode(payee.merchantCode())
                .mode(payee.mode())
                .orgId(payee.orgId())
                .merchantId(payee.merchantId())
                .storeId(payee.storeId())
                .terminalId(payee.terminalId())
                .amount(request.amount())
                .transactionRef(request.reference())
                .note(noteFor(request))
                .limits(limits)
                .build();
        return signer != null ? UpiLinkBuilder.build(payment, signer) : UpiLinkBuilder.build(payment);
    }

    /**
     * Saves the QR code that a gateway made for a {@code PENDING} request. The first one wins: if the
     * request already has one, nothing changes.
     *
     * @param id the payment ID
     * @param qr the gateway's QR code
     * @return the request as it is stored now; its {@link PaymentRequest#gatewayQr()} may be another one
     * @throws QrIvoException if the ID is unknown or the request is no longer {@code PENDING}
     */
    public PaymentRequest attachGatewayQr(String id, GatewayQr qr) {
        Objects.requireNonNull(qr, "qr");
        return change(() -> byId(id), current -> {
            if (current.status() != PaymentStatus.PENDING) {
                throw new QrIvoException("A payment that is " + current.status() + " can't get a QR code");
            }
            return current.gatewayQr() != null ? current : current.withGatewayQr(qr);
        });
    }

    private String noteFor(PaymentRequest request) {
        if (request.note() == null) {
            return request.reference();
        }
        String note = shorten(request.note(), limits.noteMaxLength() - request.reference().length() - 1);
        return note.isEmpty() ? request.reference() : note + " " + request.reference();
    }

    /** Never cuts inside a visible character, e.g. between a Tamil letter and its vowel sign. */
    private static String shorten(String text, int maxLength) {
        int[] chars = text.codePoints().toArray();
        if (chars.length <= maxLength) {
            return text;
        }
        int end = Math.max(0, maxLength);
        while (end > 0 && (belongsToPrevious(chars[end]) || chars[end - 1] == ZERO_WIDTH_JOINER)) {
            end--;
        }
        return new String(chars, 0, end).stripTrailing();
    }

    private static boolean belongsToPrevious(int codePoint) {
        return switch (Character.getType(codePoint)) {
            case Character.NON_SPACING_MARK, Character.COMBINING_SPACING_MARK, Character.ENCLOSING_MARK -> true;
            default -> codePoint == ZERO_WIDTH_JOINER || (codePoint >= 0x1F3FB && codePoint <= 0x1F3FF);
        };
    }

    /**
     * Records money that a verified source reported.
     *
     * <ul>
     *   <li>{@code PENDING}, in time, exact amount: becomes {@code PAID}.</li>
     *   <li>Wrong amount, or too late: becomes {@code NEEDS_REVIEW}.</li>
     *   <li>The same {@code externalId} again: nothing happens.</li>
     *   <li>A different {@code externalId} on a request that already has a payment or was cancelled:
     *       the status stays, the payment is added to {@link PaymentRequest#reviews()}, and
     *       {@link PaymentListener#onNeedsReview} is called.</li>
     * </ul>
     *
     * @param reference  the reference from the link
     * @param paidAmount the amount that arrived, in rupees
     * @param source     who reported it, not {@link PaymentSource#ADMIN}
     * @param externalId the payment's own ID at the source. It must be the same every time that
     *                   payment is reported, and different for every other payment
     * @return the request as it is stored now; check its status, it may not be {@code PAID}
     * @throws QrIvoException if the input is invalid or the reference is unknown
     */
    public PaymentRequest markPaid(String reference, BigDecimal paidAmount, PaymentSource source,
                                   String externalId) {
        List<String> errors = new ArrayList<>();
        Checks.notNull("Reference", reference, errors);
        Checks.amount("Paid amount", paidAmount, errors);
        Checks.notNull("Payment source", source, errors);
        if (source == PaymentSource.ADMIN) {
            errors.add("Use confirmManually for a confirmation by an admin");
        }
        Checks.externalId(externalId, errors);
        Checks.throwIfAny("Invalid payment confirmation", errors);

        return change(
                () -> store.findByReference(reference).orElseThrow(
                        () -> new QrIvoException("Unknown payment reference")),
                current -> {
                    if (current.hasPayment(externalId)) {
                        return current;
                    }
                    Instant now = now();
                    PaymentReview.Reason problem = problemWith(current, paidAmount, now);
                    return problem == null
                            ? current.paid(new PaymentConfirmation(source, externalId, null), now, retryAt(1, now))
                            : current.withReview(
                                    new PaymentReview(problem, source, externalId, paidAmount, now),
                                    retryAt(1, now));
                });
    }

    Optional<PaymentRequest> findByReference(String reference) {
        return store.findByReference(reference);
    }

    /** What {@link #markPaid} would find wrong with this payment right now. Changes nothing. */
    PaymentReview.Reason problemWith(PaymentRequest current, BigDecimal paidAmount) {
        return problemWith(current, paidAmount, now());
    }

    /** Why this payment can't be accepted automatically, or {@code null} if it can. */
    private static PaymentReview.Reason problemWith(PaymentRequest current, BigDecimal paidAmount,
                                                    Instant now) {
        return switch (current.status()) {
            case PAID, NEEDS_REVIEW -> PaymentReview.Reason.DUPLICATE_PAYMENT;
            case CANCELLED -> PaymentReview.Reason.PAID_AFTER_CANCEL;
            case EXPIRED -> PaymentReview.Reason.LATE_PAYMENT;
            case PENDING -> {
                if (current.isOverdue(now)) {
                    yield PaymentReview.Reason.LATE_PAYMENT;
                }
                yield current.amount().compareTo(paidAmount) == 0
                        ? null : PaymentReview.Reason.AMOUNT_MISMATCH;
            }
        };
    }

    /**
     * Marks a {@code PENDING} or {@code NEEDS_REVIEW} request as paid because a person checked that
     * the money arrived. <b>Call this only behind your own admin login.</b>
     *
     * <p>An {@code EXPIRED} request can't be confirmed directly. Report the late payment with
     * {@link #markPaid} first, which moves it to {@code NEEDS_REVIEW}.
     *
     * @param id        the payment ID
     * @param adminNote who confirmed it and why, up to 500 characters
     * @return the stored request, now {@code PAID}
     * @throws QrIvoException if the note is blank, the ID is unknown, or the status doesn't allow it
     */
    public PaymentRequest confirmManually(String id, String adminNote) {
        PaymentConfirmation by = new PaymentConfirmation(PaymentSource.ADMIN, null, adminNote);
        return change(() -> byId(id), current -> {
            Instant now = now();
            return current.paid(by, now, retryAt(1, now));
        });
    }

    /**
     * Cancels a {@code PENDING} or {@code NEEDS_REVIEW} request. The customer may still have the QR
     * code; if they pay, {@link PaymentListener#onNeedsReview} is called.
     *
     * @param id the payment ID
     * @return the stored request, now {@code CANCELLED}
     * @throws QrIvoException if the ID is unknown or the status doesn't allow it
     */
    public PaymentRequest cancel(String id) {
        return change(() -> byId(id), PaymentRequest::cancelled);
    }

    /**
     * Expires every {@code PENDING} request whose time is over. Call it regularly, e.g. every minute.
     *
     * @param now the current time
     * @return the requests that this call expired
     */
    public List<PaymentRequest> expireOverdue(Instant now) {
        List<PaymentRequest> expired = new ArrayList<>();
        for (PaymentRequest overdue : store.findPendingExpiredBefore(now)) {
            expire(overdue).ifPresent(expired::add);
        }
        return List.copyOf(expired);
    }

    /** Empty if someone else changed the request first, e.g. because it was just paid. */
    private Optional<PaymentRequest> expire(PaymentRequest current) {
        return replace(current, current.expired(retryAt(1, now())));
    }

    /**
     * Calls the listeners again for every change they haven't all handled yet, if its next attempt is
     * due. Call it regularly, e.g. every minute; several servers may do so at the same time.
     *
     * <p>The wait doubles after every attempt, up to 1 hour. After the last allowed attempt an error is
     * logged and the event stays in {@link PaymentRequest#pendingNotification()}, without a next
     * attempt, so it can still be found and handled by hand.
     *
     * @param now the current time
     * @return the requests whose events this call finished delivering
     */
    public List<PaymentRequest> redeliverPending(Instant now) {
        List<PaymentRequest> delivered = new ArrayList<>();
        for (PaymentRequest due : store.findNotificationsDue(now)) {
            int attempt = due.pendingNotification().attempts() + 1;
            PaymentRequest claimed = due.nextAttempt(
                    retryAt(attempt, now.truncatedTo(ChronoUnit.MILLIS)));
            // Storing the attempt first means only one server makes it.
            if (store.transition(due.id(), due.status(), due.version(), claimed)) {
                PaymentRequest result = deliver(claimed, claimed.pendingNotification().events());
                if (result.notifiedAt() != null) {
                    delivered.add(result);
                }
            }
        }
        return List.copyOf(delivered);
    }

    /** When to try again if this attempt fails; {@code null} if it is the last one. */
    private Instant retryAt(int attempt, Instant now) {
        if (attempt >= listenerAttempts) {
            return null;
        }
        Duration wait = listenerRetryDelay;
        for (int i = 1; i < attempt && wait.compareTo(MAX_LISTENER_RETRY_DELAY) < 0; i++) {
            wait = wait.multipliedBy(2);
        }
        return now.plus(wait.compareTo(MAX_LISTENER_RETRY_DELAY) < 0 ? wait : MAX_LISTENER_RETRY_DELAY);
    }

    private PaymentRequest byId(String id) {
        return Optional.ofNullable(id).flatMap(store::findById)
                .orElseThrow(() -> new QrIvoException("Unknown payment ID"));
    }

    /** Reads, decides and replaces. After a lost race it decides again from the new state. */
    private PaymentRequest change(Supplier<PaymentRequest> read, UnaryOperator<PaymentRequest> decide) {
        for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
            PaymentRequest current = read.get();
            PaymentRequest updated = decide.apply(current);
            if (updated == current) {
                return current;
            }
            Optional<PaymentRequest> stored = replace(current, updated);
            if (stored.isPresent()) {
                return stored.get();
            }
        }
        throw gaveUp();
    }

    /** Stores the change and tells the listeners. Empty if someone else changed the request first. */
    private Optional<PaymentRequest> replace(PaymentRequest current, PaymentRequest updated) {
        if (!store.transition(current.id(), current.status(), current.version(), updated)) {
            return Optional.empty();
        }
        // Only the new event: an older one may be running on another thread right now.
        PaymentEvent event = updated.reviews().size() > current.reviews().size() ? PaymentEvent.NEEDS_REVIEW
                : switch (updated.status()) {
                    case PAID -> PaymentEvent.PAID;
                    case EXPIRED -> PaymentEvent.EXPIRED;
                    default -> null;
                };
        return Optional.of(event == null ? updated : deliver(updated, Set.of(event)));
    }

    /** Calls every listener. Returns the stored state, with {@code notifiedAt} set if all is delivered. */
    private PaymentRequest deliver(PaymentRequest payment, Set<PaymentEvent> events) {
        boolean allSucceeded = true;
        for (PaymentEvent event : events) {
            for (PaymentListener listener : listeners) {
                try {
                    event.send(listener, payment);
                } catch (RuntimeException e) {
                    allSucceeded = false;
                    logFailure(payment, event, e);
                }
            }
        }
        return allSucceeded ? markDelivered(payment, events) : payment;
    }

    private static void logFailure(PaymentRequest payment, PaymentEvent event, RuntimeException e) {
        PendingNotification pending = payment.pendingNotification();
        boolean last = pending.nextAttemptAt() == null;
        LOG.log(last ? System.Logger.Level.ERROR : System.Logger.Level.WARNING,
                "Payment listener failed for event " + event + " of payment " + payment.id() + ", attempt "
                        + pending.attempts() + (last ? "; giving up, handle it by hand"
                        : "; trying again after " + pending.nextAttemptAt()), e);
    }

    private PaymentRequest markDelivered(PaymentRequest shown, Set<PaymentEvent> events) {
        try {
            for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
                PaymentRequest current = byId(shown.id());
                PaymentRequest updated = current.delivered(events, shown, now());
                if (updated == current || store.transition(
                        current.id(), current.status(), current.version(), updated)) {
                    return updated;
                }
            }
            throw gaveUp();
        } catch (RuntimeException e) {
            // The payment itself is stored, so don't fail it. Listeners are just called once more.
            LOG.log(System.Logger.Level.WARNING,
                    "Could not store that listeners were told about payment " + shown.id(), e);
            return shown;
        }
    }

    /** Millisecond precision, so a time is the same after a round trip through any database. */
    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }

    private static IllegalStateException gaveUp() {
        return new IllegalStateException("Could not store the payment after " + MAX_ATTEMPTS
                + " attempts; check that the PaymentStore returns the latest state");
    }

    /** Builder for {@link PaymentService}. Not thread-safe. */
    public static final class Builder {

        private final PaymentStore store;
        private final PayeeRegistry payees;
        private final List<PaymentListener> listeners = new ArrayList<>();
        private ReferenceGenerator references = new ReferenceGenerator();
        private UpiValidator.Limits limits = UpiValidator.Limits.defaults();
        private UpiLinkSigner signer;
        private Duration expiry = DEFAULT_EXPIRY;
        private Clock clock = Clock.systemUTC();
        private int listenerAttempts = DEFAULT_LISTENER_ATTEMPTS;
        private Duration listenerRetryDelay = DEFAULT_LISTENER_RETRY_DELAY;

        private Builder(PaymentStore store, PayeeRegistry payees) {
            this.store = Objects.requireNonNull(store, "store");
            this.payees = Objects.requireNonNull(payees, "payees");
        }

        /**
         * Sets how references are made. Default: no prefix.
         *
         * @param references the generator
         * @return this builder
         */
        public Builder references(ReferenceGenerator references) {
            this.references = Objects.requireNonNull(references, "references");
            return this;
        }

        /**
         * Sets the limits links are checked against.
         *
         * @param limits the limits
         * @return this builder
         */
        public Builder limits(UpiValidator.Limits limits) {
            this.limits = Objects.requireNonNull(limits, "limits");
            return this;
        }

        /**
         * Signs every link. Read the warning on {@link UpiLinkSigner} first.
         *
         * @param signer the signer, or {@code null} for unsigned links (the default)
         * @return this builder
         */
        public Builder signer(UpiLinkSigner signer) {
            this.signer = signer;
            return this;
        }

        /**
         * Sets how long a new request can be paid. Default: {@link #DEFAULT_EXPIRY}.
         *
         * @param expiry from 1 second to 365 days
         * @return this builder
         */
        public Builder expiry(Duration expiry) {
            this.expiry = Objects.requireNonNull(expiry, "expiry");
            return this;
        }

        /**
         * Sets the clock, e.g. a fixed one in tests.
         *
         * @param clock the clock
         * @return this builder
         */
        public Builder clock(Clock clock) {
            this.clock = Objects.requireNonNull(clock, "clock");
            return this;
        }

        /**
         * Adds a listener. Listeners are called in the order they were added.
         *
         * @param listener the listener
         * @return this builder
         */
        public Builder listener(PaymentListener listener) {
            this.listeners.add(Objects.requireNonNull(listener, "listener"));
            return this;
        }

        /**
         * Sets how often listeners are called again if one of them throws. Default:
         * {@link #DEFAULT_LISTENER_ATTEMPTS} and {@link #DEFAULT_LISTENER_RETRY_DELAY}.
         *
         * @param maxAttempts calls per event, including the first one; from 1 (never retry) to 100
         * @param firstDelay  wait before the second call, from 1 second to 1 hour. It doubles after
         *                    every attempt, up to 1 hour. Must be longer than listeners take
         * @return this builder
         */
        public Builder listenerRetries(int maxAttempts, Duration firstDelay) {
            this.listenerAttempts = maxAttempts;
            this.listenerRetryDelay = Objects.requireNonNull(firstDelay, "firstDelay");
            return this;
        }

        /**
         * Creates the service.
         *
         * @return the service
         * @throws QrIvoException if the expiry or listener retries are out of range, or references don't fit the limits
         */
        public PaymentService build() {
            List<String> errors = new ArrayList<>();
            if (expiry.compareTo(Duration.ofSeconds(1)) < 0 || expiry.compareTo(MAX_EXPIRY) > 0) {
                errors.add("Expiry is " + expiry + "; expected 1 second to " + MAX_EXPIRY.toDays() + " days");
            }
            int max = Math.min(limits.transactionRefMaxLength(), limits.noteMaxLength());
            if (references.length() > max) {
                errors.add("References are " + references.length() + " chars, but the limits for the"
                        + " transaction ref and note allow only " + max);
            }
            if (listenerAttempts < 1 || listenerAttempts > 100) {
                errors.add("Listener attempts is " + listenerAttempts + "; expected 1 to 100");
            }
            if (listenerRetryDelay.compareTo(Duration.ofSeconds(1)) < 0
                    || listenerRetryDelay.compareTo(MAX_LISTENER_RETRY_DELAY) > 0) {
                errors.add("Listener retry delay is " + listenerRetryDelay + "; expected 1 second to 1 hour");
            }
            Checks.throwIfAny("Invalid payment settings", errors);
            return new PaymentService(this);
        }
    }
}
