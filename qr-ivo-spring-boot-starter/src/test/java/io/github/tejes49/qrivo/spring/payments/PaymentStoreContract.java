package io.github.tejes49.qrivo.spring.payments;

import io.github.tejes49.qrivo.core.Payee;
import io.github.tejes49.qrivo.core.QrIvoException;
import io.github.tejes49.qrivo.payments.CreatedPayment;
import io.github.tejes49.qrivo.payments.GatewayQr;
import io.github.tejes49.qrivo.payments.PaymentConfirmation;
import io.github.tejes49.qrivo.payments.PaymentEvent;
import io.github.tejes49.qrivo.payments.PaymentListener;
import io.github.tejes49.qrivo.payments.PaymentRequest;
import io.github.tejes49.qrivo.payments.PaymentReview;
import io.github.tejes49.qrivo.payments.PaymentService;
import io.github.tejes49.qrivo.payments.PaymentSource;
import io.github.tejes49.qrivo.payments.PaymentStore;
import io.github.tejes49.qrivo.payments.PendingNotification;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import static io.github.tejes49.qrivo.payments.PaymentStatus.CANCELLED;
import static io.github.tejes49.qrivo.payments.PaymentStatus.EXPIRED;
import static io.github.tejes49.qrivo.payments.PaymentStatus.NEEDS_REVIEW;
import static io.github.tejes49.qrivo.payments.PaymentStatus.PAID;
import static io.github.tejes49.qrivo.payments.PaymentStatus.PENDING;
import static io.github.tejes49.qrivo.spring.payments.TestSupport.T0;
import static io.github.tejes49.qrivo.spring.payments.TestSupport.next;
import static io.github.tejes49.qrivo.spring.payments.TestSupport.pending;
import static io.github.tejes49.qrivo.spring.payments.TestSupport.request;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * What every {@link PaymentStore} must do. The in-memory store and the JDBC store (H2, and H2 acting as
 * PostgreSQL and MySQL) run exactly these tests.
 */
abstract class PaymentStoreContract {

    private static final GatewayQr QR_BOTH = new GatewayQr("qr_Both01", "upi://pay?pa=rzp@icici&am=499.00&cu=INR",
            "https://rzp.io/i/Both01", T0.plus(Duration.ofMinutes(30)));
    private static final GatewayQr QR_CONTENT = new GatewayQr("qr_Content01", "upi://pay?pa=rzp@icici&am=499.00",
            null, T0.plus(Duration.ofMinutes(30)));
    private static final GatewayQr QR_IMAGE = new GatewayQr("qr_Image01", null, "https://rzp.io/i/Image01",
            T0.plus(Duration.ofMinutes(30)));

    protected PaymentStore store;

    /** A new, empty store. */
    abstract PaymentStore newStore();

    @BeforeEach
    void createStore() {
        store = newStore();
    }

    private PaymentRequest stored(String id) {
        return store.findById(id).orElseThrow();
    }

    // ---------- round trips ----------

    @Test
    void keepsEveryFieldOfAPaidRequestWithReviewsAndPendingEvents() {
        PaymentReview first = new PaymentReview(PaymentReview.Reason.DUPLICATE_PAYMENT, PaymentSource.GATEWAY_WEBHOOK,
                "pay_Second", new BigDecimal("499.00"), T0.plusSeconds(90));
        PaymentReview second = new PaymentReview(PaymentReview.Reason.DUPLICATE_PAYMENT, PaymentSource.BANK_STATEMENT,
                "UTR123456789", new BigDecimal("12.50"), T0.plusSeconds(120));
        PaymentRequest paid = request("id1", "ORD-1/தமிழ்", "BK7Q2M9", PAID, T0, QR_BOTH,
                new PaymentConfirmation(PaymentSource.GATEWAY_WEBHOOK, "pay_First", null), List.of(first, second),
                null, new PendingNotification(Set.of(PaymentEvent.PAID, PaymentEvent.NEEDS_REVIEW), 3,
                        T0.plusSeconds(300)), "2 bags of cement — நன்றி 🙏", 7);

        assertThat(store.save(paid)).isTrue();

        assertThat(stored("id1")).isEqualTo(paid);
        assertThat(store.findByReference("BK7Q2M9")).contains(paid);
        assertThat(store.findByOrderId("ORD-1/தமிழ்")).containsExactly(paid);
    }

    @Test
    void keepsAnAdminConfirmationTheNotifiedTimeAndALastAttemptWithoutNextTime() {
        PaymentRequest admin = request("id1", "ORD1", "REF1", PAID, T0, null,
                new PaymentConfirmation(PaymentSource.ADMIN, null, "Checked the bank app, Ravi"), List.of(),
                T0.plusSeconds(61), null, null, 2);
        PaymentRequest lastAttempt = request("id2", "ORD2", "REF2", EXPIRED, T0, null, null, List.of(), null,
                new PendingNotification(Set.of(PaymentEvent.EXPIRED), 10, null), null, 11);
        store.save(admin);
        store.save(lastAttempt);

        assertThat(stored("id1")).isEqualTo(admin);
        assertThat(stored("id2")).isEqualTo(lastAttempt);
    }

    @Test
    void keepsEveryKindOfGatewayQr() {
        List<PaymentRequest> requests = List.of(
                request("id1", "ORD1", "REF1", PENDING, T0, QR_BOTH, null, List.of(), null, null, null, 1),
                request("id2", "ORD2", "REF2", PENDING, T0, QR_CONTENT, null, List.of(), null, null, null, 1),
                request("id3", "ORD3", "REF3", PENDING, T0, QR_IMAGE, null, List.of(), null, null, null, 1),
                request("id4", "ORD4", "REF4", PENDING, T0, null, null, List.of(), null, null, null, 0));
        requests.forEach(store::save);
        for (PaymentRequest r : requests) {
            assertThat(stored(r.id())).isEqualTo(r);
        }
    }

    @Test
    void returnsEmptyForUnknownKeys() {
        store.save(pending("id1", "ORD1", "REF1"));
        assertThat(store.findById("nope")).isEmpty();
        assertThat(store.findByReference("nope")).isEmpty();
        assertThat(store.findByOrderId("nope")).isEmpty();
        assertThat(store.findById("ID1")).as("IDs are case-sensitive").isEmpty();
        assertThat(store.findByReference("ref1")).as("references are case-sensitive").isEmpty();
    }

    // ---------- saving ----------

    @Test
    void refusesTakenIdReferenceAndSecondPendingForOrder() {
        assertThat(store.save(pending("id1", "ORD1", "REF1"))).isTrue();
        assertThat(store.save(pending("id1", "ORD2", "REF2"))).as("same ID").isFalse();
        assertThat(store.save(pending("id2", "ORD2", "REF1"))).as("same reference").isFalse();
        assertThat(store.save(pending("id2", "ORD1", "REF2"))).as("second PENDING for the order").isFalse();
        assertThat(store.save(pending("id2", "ORD2", "REF2"))).isTrue();
        assertThat(store.save(pending("id3", "ord1", "REF3"))).as("order IDs are case-sensitive").isTrue();
        assertThat(store.findByOrderId("ORD1")).extracting(PaymentRequest::id).containsExactly("id1");
    }

    @Test
    void allowsANewPendingRequestOnceTheOrderHasNoOtherOne() {
        PaymentRequest first = pending("id1", "ORD1", "REF1");
        store.save(first);
        PaymentRequest cancelled = next(first, CANCELLED, null);
        assertThat(store.transition("id1", PENDING, 0, cancelled)).isTrue();

        PaymentRequest second = request("id2", "ORD1", "REF2", PENDING, T0.plusSeconds(5), null, null, List.of(),
                null, null, null, 0);
        assertThat(store.save(second)).isTrue();
        assertThat(store.save(pending("id3", "ORD1", "REF3"))).isFalse();
        assertThat(store.findByOrderId("ORD1")).containsExactly(cancelled, second);
    }

    @Test
    void listsAnOrdersRequestsOldestFirst() {
        PaymentRequest newest = request("idA", "ORD1", "REF1", EXPIRED, T0.plusSeconds(20), null, null, List.of(),
                null, null, null, 1);
        PaymentRequest oldest = request("idB", "ORD1", "REF2", EXPIRED, T0, null, null, List.of(), null, null, null, 1);
        PaymentRequest middle = request("idC", "ORD1", "REF3", PENDING, T0.plusSeconds(10), null, null, List.of(),
                null, null, null, 0);
        store.save(newest);
        store.save(oldest);
        store.save(middle);
        assertThat(store.findByOrderId("ORD1")).containsExactly(oldest, middle, newest);
    }

    // ---------- finding work ----------

    @Test
    void findsOnlyPendingRequestsThatAreOverdue() {
        PaymentRequest request = pending("id1", "ORD1", "REF1");
        store.save(request);
        store.save(request("id2", "ORD2", "REF2", CANCELLED, T0, null, null, List.of(), null, null, null, 1));
        assertThat(store.findPendingExpiredBefore(request.expiresAt())).isEmpty();
        assertThat(store.findPendingExpiredBefore(request.expiresAt().plusMillis(1))).containsExactly(request);
        assertThat(store.findPendingExpiredBefore(Instant.MAX)).containsExactly(request);
        store.transition("id1", PENDING, 0, next(request, CANCELLED, null));
        assertThat(store.findPendingExpiredBefore(Instant.MAX)).isEmpty();
    }

    @Test
    void findsNotificationsOnlyWhenTheirNextAttemptIsDue() {
        PaymentRequest due = request("id1", "ORD1", "REF1", EXPIRED, T0, null, null, List.of(), null,
                new PendingNotification(Set.of(PaymentEvent.EXPIRED), 1, T0.plusSeconds(120)), null, 1);
        PaymentRequest lastAttempt = request("id2", "ORD2", "REF2", EXPIRED, T0, null, null, List.of(), null,
                new PendingNotification(Set.of(PaymentEvent.EXPIRED), 10, null), null, 9);
        store.save(due);
        store.save(lastAttempt);
        store.save(pending("id3", "ORD3", "REF3"));
        assertThat(store.findNotificationsDue(T0.plusSeconds(119))).isEmpty();
        assertThat(store.findNotificationsDue(T0.plusSeconds(120))).containsExactly(due);
        assertThat(store.findNotificationsDue(Instant.MAX)).containsExactly(due);
    }

    @Test
    void findsPendingRequestsWithAGatewayQr() {
        PaymentRequest without = pending("id1", "ORD1", "REF1");
        PaymentRequest with = pending("id2", "ORD2", "REF2");
        store.save(without);
        store.save(with);
        assertThat(store.findPendingWithGatewayQr()).isEmpty();

        PaymentRequest attached = next(with, PENDING, QR_IMAGE);
        assertThat(store.transition("id2", PENDING, 0, attached)).isTrue();
        assertThat(store.findPendingWithGatewayQr()).containsExactly(attached);

        assertThat(store.transition("id2", PENDING, 1, next(attached, CANCELLED, QR_IMAGE))).isTrue();
        assertThat(store.findPendingWithGatewayQr()).isEmpty();
    }

    // ---------- compare-and-set ----------

    @Test
    void transitionSucceedsOnlyForTheExpectedStatusAndVersion() {
        PaymentRequest request = pending("id1", "ORD1", "REF1");
        PaymentRequest cancelled = next(request, CANCELLED, null);
        assertThat(store.transition("id1", PENDING, 0, cancelled)).as("not stored yet").isFalse();
        store.save(request);

        PaymentRequest withQr = next(request, PENDING, QR_BOTH);
        assertThat(store.transition("id1", PENDING, 0, withQr)).isTrue();
        assertThat(store.transition("id1", PENDING, 0, cancelled)).as("old version").isFalse();
        assertThat(store.transition("id1", NEEDS_REVIEW, 1, next(withQr, CANCELLED, QR_BOTH)))
                .as("wrong status").isFalse();
        assertThat(stored("id1")).isEqualTo(withQr);
    }

    @Test
    void transitionRejectsForbiddenMovesAndBrokenVersions() {
        PaymentRequest request = pending("id1", "ORD1", "REF1");
        store.save(request);
        PaymentRequest expired = request("id1", "ORD1", "REF1", EXPIRED, T0, null, null, List.of(), null,
                new PendingNotification(Set.of(PaymentEvent.EXPIRED), 1, T0), null, 1);

        assertThatThrownBy(() -> store.transition("id1", CANCELLED, 0, expired))
                .isInstanceOf(QrIvoException.class).hasMessageContaining("CANCELLED can't become EXPIRED");
        assertThatThrownBy(() -> store.transition("other", PENDING, 0, expired)).isInstanceOf(QrIvoException.class);
        assertThatThrownBy(() -> store.transition("id1", PENDING, 5, expired)).isInstanceOf(QrIvoException.class);
        assertThat(stored("id1")).isEqualTo(request);
    }

    @Test
    void transitionKeepsNewReviewsAndOldOnes() {
        PaymentRequest request = pending("id1", "ORD1", "REF1");
        store.save(request);
        PaymentReview late = new PaymentReview(PaymentReview.Reason.AMOUNT_MISMATCH, PaymentSource.GATEWAY_API,
                "pay_A", new BigDecimal("1.00"), T0.plusSeconds(10));
        PaymentRequest review = request("id1", "ORD1", "REF1", NEEDS_REVIEW, T0, null, null, List.of(late), null,
                new PendingNotification(Set.of(PaymentEvent.NEEDS_REVIEW), 1, T0.plusSeconds(70)), null, 1);
        assertThat(store.transition("id1", PENDING, 0, review)).isTrue();

        PaymentReview another = new PaymentReview(PaymentReview.Reason.DUPLICATE_PAYMENT, PaymentSource.BANK_STATEMENT,
                "UTR1", new BigDecimal("499.00"), T0.plusSeconds(20));
        PaymentRequest twoReviews = request("id1", "ORD1", "REF1", NEEDS_REVIEW, T0, null, null,
                List.of(late, another), null, new PendingNotification(Set.of(PaymentEvent.NEEDS_REVIEW), 1,
                        T0.plusSeconds(80)), null, 2);
        assertThat(store.transition("id1", NEEDS_REVIEW, 1, twoReviews)).isTrue();
        assertThat(stored("id1")).isEqualTo(twoReviews);

        PaymentRequest lostRace = request("id1", "ORD1", "REF1", NEEDS_REVIEW, T0, null, null,
                List.of(late, another, another), null, new PendingNotification(Set.of(PaymentEvent.NEEDS_REVIEW), 1,
                        T0.plusSeconds(90)), null, 2);
        assertThat(store.transition("id1", NEEDS_REVIEW, 1, lostRace)).isFalse();
        assertThat(stored("id1")).isEqualTo(twoReviews);
    }

    // ---------- through PaymentService ----------

    private PaymentService service(TestSupport.MutableClock clock, PaymentListener... listeners) {
        Payee shop = Payee.builder("shop").vpa("shop@okaxis").name("Test Shop").build();
        PaymentService.Builder builder = PaymentService.builder(store, id -> Optional.of(shop).filter(p -> p.id().equals(id)))
                .clock(clock).expiry(Duration.ofMinutes(35));
        for (PaymentListener listener : listeners) {
            builder.listener(listener);
        }
        return builder.build();
    }

    @Test
    void serviceRoundTripsReviewsAndConfirmations() {
        TestSupport.MutableClock clock = new TestSupport.MutableClock();
        PaymentService payments = service(clock);
        PaymentRequest created = payments.create("ORD1", new BigDecimal("499"), "shop", "Cement").request();

        PaymentRequest wrongAmount = payments.markPaid(created.reference(), new BigDecimal("49.90"),
                PaymentSource.GATEWAY_WEBHOOK, "pay_Wrong");
        assertThat(wrongAmount.status()).isEqualTo(NEEDS_REVIEW);
        assertThat(stored(created.id())).isEqualTo(wrongAmount);

        clock.advance(Duration.ofSeconds(5));
        PaymentRequest confirmed = payments.confirmManually(created.id(), "Customer paid the rest in cash");
        assertThat(stored(created.id())).isEqualTo(confirmed);

        clock.advance(Duration.ofSeconds(5));
        PaymentRequest doublePaid = payments.markPaid(created.reference(), new BigDecimal("499.00"),
                PaymentSource.BANK_STATEMENT, "UTR42");
        assertThat(doublePaid.status()).isEqualTo(PAID);
        assertThat(doublePaid.reviews()).hasSize(2);
        assertThat(stored(created.id())).isEqualTo(doublePaid);

        assertThat(payments.markPaid(created.reference(), new BigDecimal("499.00"), PaymentSource.BANK_STATEMENT,
                "UTR42")).as("the same payment again changes nothing").isEqualTo(doublePaid);
    }

    @Test
    void aFailedListenerIsCalledAgainAndThenMarkedNotified() {
        TestSupport.MutableClock clock = new TestSupport.MutableClock();
        AtomicInteger calls = new AtomicInteger();
        PaymentListener failsOnce = new PaymentListener() {
            @Override
            public void onPaid(PaymentRequest payment) {
                if (calls.incrementAndGet() == 1) {
                    throw new IllegalStateException("order database down");
                }
            }
        };
        PaymentService payments = service(clock, failsOnce);
        PaymentRequest created = payments.create("ORD1", new BigDecimal("10"), "shop").request();

        PaymentRequest paid = payments.markPaid(created.reference(), new BigDecimal("10.00"),
                PaymentSource.GATEWAY_WEBHOOK, "pay_1");
        assertThat(stored(created.id()).pendingNotification().events()).containsExactly(PaymentEvent.PAID);
        assertThat(stored(created.id()).notifiedAt()).isNull();

        clock.advance(PaymentService.DEFAULT_LISTENER_RETRY_DELAY);
        assertThat(payments.redeliverPending(clock.instant())).hasSize(1);
        assertThat(calls).hasValue(2);
        PaymentRequest delivered = stored(created.id());
        assertThat(delivered.pendingNotification()).isNull();
        assertThat(delivered.notifiedAt()).isEqualTo(clock.instant());
        assertThat(delivered.version()).isGreaterThan(paid.version());
    }

    @Test
    void manyThreadsReportingPaymentsForOneRequestGiveOnePaidAndReviewsForTheRest() throws Exception {
        PaymentService payments = service(new TestSupport.MutableClock());
        PaymentRequest created = payments.create("ORD1", new BigDecimal("10"), "shop").request();
        int threads = 12;
        List<PaymentRequest> results = race(threads, i -> payments.markPaid(created.reference(),
                new BigDecimal("10.00"), PaymentSource.GATEWAY_WEBHOOK, "pay_" + i));

        PaymentRequest last = stored(created.id());
        assertThat(last.status()).isEqualTo(PAID);
        assertThat(last.reviews()).hasSize(threads - 1)
                .allMatch(r -> r.reason() == PaymentReview.Reason.DUPLICATE_PAYMENT);
        assertThat(results).hasSize(threads);
    }

    @Test
    void manyThreadsCreatingForOneOrderGetTheSameRequest() throws Exception {
        PaymentService payments = service(new TestSupport.MutableClock());
        List<CreatedPayment> results = race(12, i -> payments.create("ORD1", new BigDecimal("10"), "shop"));
        assertThat(results).extracting(c -> c.request().id()).containsOnly(results.get(0).request().id());
        assertThat(store.findByOrderId("ORD1")).hasSize(1);
    }

    private static <T> List<T> race(int threads, ThrowingFunction<T> task) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<T>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                int n = i;
                futures.add(pool.submit((Callable<T>) () -> {
                    start.await();
                    return task.apply(n);
                }));
            }
            start.countDown();
            List<T> results = Collections.synchronizedList(new ArrayList<>());
            for (Future<T> f : futures) {
                results.add(f.get());
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    @FunctionalInterface
    interface ThrowingFunction<T> {
        T apply(int i) throws Exception;
    }
}
