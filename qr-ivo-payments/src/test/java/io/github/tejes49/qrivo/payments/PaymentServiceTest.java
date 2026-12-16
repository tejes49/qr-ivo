package io.github.tejes49.qrivo.payments;

import io.github.tejes49.qrivo.core.Payee;
import io.github.tejes49.qrivo.core.QrIvoException;
import io.github.tejes49.qrivo.core.UpiValidator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.IntFunction;

import static io.github.tejes49.qrivo.payments.PaymentSource.BANK_STATEMENT;
import static io.github.tejes49.qrivo.payments.PaymentSource.GATEWAY_API;
import static io.github.tejes49.qrivo.payments.PaymentSource.GATEWAY_WEBHOOK;
import static io.github.tejes49.qrivo.payments.PaymentStatus.CANCELLED;
import static io.github.tejes49.qrivo.payments.PaymentStatus.EXPIRED;
import static io.github.tejes49.qrivo.payments.PaymentStatus.NEEDS_REVIEW;
import static io.github.tejes49.qrivo.payments.PaymentStatus.PAID;
import static io.github.tejes49.qrivo.payments.PaymentStatus.PENDING;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PaymentServiceTest {

    private static final BigDecimal AMOUNT = new BigDecimal("499");
    private static final Map<String, Payee> PAYEES = Map.of(
            "shop", Payee.builder("shop").vpa("shop@okaxis").name("Test Shop").build(),
            "ravi", Payee.builder("ravi").vpa("ravi@ybl").name("Ravi").build());

    private final FakeClock clock = new FakeClock();
    private final InMemoryPaymentStore store = new InMemoryPaymentStore();
    private final Recorder events = new Recorder();
    private final PaymentService service = builder().listener(events).build();

    private PaymentService.Builder builder() {
        return PaymentService.builder(store, id -> Optional.ofNullable(PAYEES.get(id)))
                .references(new ReferenceGenerator("BK")).clock(clock);
    }

    private PaymentRequest create() {
        return service.create("ORD1", AMOUNT, "shop").request();
    }

    private PaymentRequest pay(PaymentRequest p, String externalId) {
        return service.markPaid(p.reference(), p.amount(), GATEWAY_WEBHOOK, externalId);
    }

    private PaymentRequest stored(PaymentRequest p) {
        return store.findById(p.id()).orElseThrow();
    }

    /** A stored request in the given status. */
    private PaymentRequest in(PaymentStatus status) {
        PaymentRequest p = create();
        switch (status) {
            case PENDING -> { }
            case PAID -> pay(p, "pay_1");
            case CANCELLED -> service.cancel(p.id());
            case NEEDS_REVIEW -> service.markPaid(p.reference(), BigDecimal.ONE, GATEWAY_WEBHOOK, "pay_1");
            case EXPIRED -> {
                clock.advance(Duration.ofMinutes(31));
                service.expireOverdue(clock.instant());
            }
        }
        events.clear();
        assertThat(stored(p).status()).isEqualTo(status);
        return stored(p);
    }

    // ---- create ----

    @Test
    void createStoresAPendingRequestAndBuildsItsLink() {
        CreatedPayment created = service.create("ORD1", AMOUNT, "shop");
        PaymentRequest p = created.request();
        assertThat(p.status()).isEqualTo(PENDING);
        assertThat(p.id()).matches("[0-9A-Z]{26}");
        assertThat(p.createdAt()).isEqualTo(clock.instant());
        assertThat(p.expiresAt()).isEqualTo(clock.instant().plus(Duration.ofMinutes(30)));
        assertThat(p.version()).isZero();
        assertThat(stored(p)).isEqualTo(p);
        assertThat(created.link()).isEqualTo("upi://pay?pa=shop@okaxis&pn=Test%20Shop&tr=" + p.reference()
                + "&tn=" + p.reference() + "&am=499.00&cu=INR");
        assertThat(service.link(p)).isEqualTo(created.link());
        assertThat(events.all).isEmpty();
    }

    @Test
    void createAgainReturnsTheSamePendingRequest() {
        CreatedPayment first = service.create("ORD1", AMOUNT, "shop");
        clock.advance(Duration.ofMinutes(30));
        assertThat(service.create("ORD1", new BigDecimal("499.00"), "shop")).isEqualTo(first);
        assertThat(service.create("ORD2", AMOUNT, "shop").request().id()).isNotEqualTo(first.request().id());
    }

    @Test
    void createAgainAfterExpiryExpiresTheOldRequestAndMakesANewOne() {
        PaymentRequest old = create();
        clock.advance(Duration.ofMinutes(31));
        PaymentRequest fresh = create();
        assertThat(fresh.id()).isNotEqualTo(old.id());
        assertThat(fresh.reference()).isNotEqualTo(old.reference());
        assertThat(stored(old).status()).isEqualTo(EXPIRED);
        assertThat(events.all).containsExactly("expired " + old.id());
    }

    @Test
    void createRefusesToReuseAPendingRequestWithAnotherAmountOrPayee() {
        PaymentRequest p = create();
        assertThatThrownBy(() -> service.create("ORD1", new BigDecimal("500"), "shop"))
                .isInstanceOf(QrIvoException.class).hasMessageContaining("pending payment of 499.00");
        assertThatThrownBy(() -> service.create("ORD1", AMOUNT, "ravi"))
                .isInstanceOf(QrIvoException.class).hasMessageContaining("payee 'shop'");
        service.cancel(p.id());
        assertThat(service.create("ORD1", new BigDecimal("500"), "ravi").link())
                .contains("pa=ravi@ybl").contains("am=500.00");
    }

    @Test
    void createRefusesAnOrderThatIsPaidOrInReview() {
        in(PAID);
        assertThatThrownBy(this::create).isInstanceOf(QrIvoException.class)
                .hasMessage("Order 'ORD1' is already paid");
        PaymentRequest other = service.create("ORD2", AMOUNT, "shop").request();
        service.markPaid(other.reference(), BigDecimal.ONE, GATEWAY_WEBHOOK, "pay_2");
        assertThatThrownBy(() -> service.create("ORD2", AMOUNT, "shop")).isInstanceOf(QrIvoException.class)
                .hasMessageContaining("needs review");
    }

    @Test
    void createRejectsBadInputAndStoresNothing() {
        assertThatThrownBy(() -> service.create(" ", null, "shop@okaxis"))
                .isInstanceOfSatisfying(QrIvoException.class, e -> assertThat(e.getErrors()).hasSize(3));
        assertThatThrownBy(() -> service.create("ORD1", AMOUNT, "nobody"))
                .isInstanceOf(QrIvoException.class).hasMessage("Unknown payee 'nobody'");
        assertThatThrownBy(() -> service.create("ORD1", new BigDecimal("1E+999999999"), "shop"))
                .isInstanceOf(QrIvoException.class).hasMessageContaining("too large");
        PaymentService capped = builder()
                .limits(UpiValidator.Limits.defaults().withMaxAmount(new BigDecimal("100"))).build();
        assertThatThrownBy(() -> capped.create("ORD1", AMOUNT, "shop")).isInstanceOf(QrIvoException.class);
        assertThat(store.findByOrderId("ORD1")).isEmpty();
    }

    @Test
    void signerIsUsed() {
        Payee merchant = Payee.builder("m").vpa("merchant@okaxis").name("M").mode("05").orgId("123456").build();
        PaymentService signing = PaymentService.builder(store, id -> Optional.of(merchant))
                .signer(link -> "c2ln").build();
        assertThat(signing.create("ORD1", AMOUNT, "m").link()).endsWith("&sign=c2ln");
    }

    // ---- gateway QR ----

    @Test
    void firstGatewayQrIsSavedAndSurvivesEveryChange() {
        PaymentRequest p = create();
        GatewayQr first = new GatewayQr("qr_1", null, "https://example.com/1", p.expiresAt());
        assertThat(service.attachGatewayQr(p.id(), first).gatewayQr()).isEqualTo(first);
        GatewayQr second = new GatewayQr("qr_2", null, "https://example.com/2", p.expiresAt());
        assertThat(service.attachGatewayQr(p.id(), second).gatewayQr()).isEqualTo(first);
        assertThat(events.all).isEmpty();
        assertThat(pay(p, "pay_1").gatewayQr()).isEqualTo(first);
        assertThat(pay(p, "pay_2").gatewayQr()).isEqualTo(first);
        assertThatThrownBy(() -> service.attachGatewayQr(p.id(), second)).isInstanceOf(QrIvoException.class)
                .hasMessageContaining("PAID can't get a QR code");
    }

    // ---- note ----

    /** The decoded tn of a link for an order with this note. */
    private String noteInLink(PaymentService s, String note) {
        CreatedPayment created = s.create("ORD1", AMOUNT, "shop", note);
        String link = created.link();
        assertThat(s.link(stored(created.request()))).isEqualTo(link);
        String tn = URLDecoder.decode(link.replaceAll(".*&tn=([^&]*)&.*", "$1"), StandardCharsets.UTF_8);
        assertThat(tn).endsWith(created.request().reference());
        assertThat(link).contains("&tr=" + created.request().reference() + "&");
        assertThat(tn.codePointCount(0, tn.length())).isLessThanOrEqualTo(50);
        return tn.substring(0, tn.length() - created.request().reference().length());
    }

    @Test
    void appNoteComesBeforeTheReference() {
        assertThat(noteInLink(service, "  Order 123 ")).isEqualTo("Order 123 ");
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "   "})
    void withoutAnAppNoteTheNoteIsTheReference(String note) {
        assertThat(noteInLink(service, note)).isEmpty();
    }

    @Test
    void longAppNoteIsShortenedToFitButStoredWhole() {
        // limit 50 - reference 22 - space 1 = 27 characters for the app note
        assertThat(noteInLink(service, "x".repeat(27))).isEqualTo("x".repeat(27) + " ");
        assertThat(store.findByOrderId("ORD1")).hasSize(1);
        service.cancel(store.findByOrderId("ORD1").get(0).id());
        assertThat(noteInLink(service, "x".repeat(28))).isEqualTo("x".repeat(27) + " ");
        assertThat(store.findByOrderId("ORD1").get(1).note()).hasSize(28);
    }

    @Test
    void shorteningLeavesNoDoubleSpace() {
        assertThat(noteInLink(service, "x".repeat(26) + " more words")).isEqualTo("x".repeat(26) + " ");
    }

    @Test
    void shorteningNeverSplitsAVisibleCharacter() {
        String kaa = "\u0B95\u0BBE";                                     // Tamil letter + vowel sign
        assertThat(noteInLink(service, "x".repeat(26) + kaa + "y")).isEqualTo("x".repeat(26) + " ");
        service.cancel(store.findByOrderId("ORD1").get(0).id());
        String family = "\uD83D\uDC69\u200D\uD83D\uDC67";                 // two emoji joined into one
        assertThat(noteInLink(service, "x".repeat(25) + family)).isEqualTo("x".repeat(25) + " ");
        service.cancel(store.findByOrderId("ORD1").get(1).id());
        String cart = "\uD83D\uDED2";                                     // one emoji, two Java chars
        assertThat(noteInLink(service, cart.repeat(30))).isEqualTo(cart.repeat(27) + " ");
    }

    @Test
    void appNoteIsDroppedIfOnlyTheReferenceFits() {
        for (int limit : new int[] {22, 23}) {
            PaymentService tight = builder().limits(UpiValidator.Limits.defaults().withNoteMaxLength(limit)).build();
            assertThat(noteInLink(tight, "Order 123")).isEmpty();
        }
        PaymentService oneMore = builder().limits(UpiValidator.Limits.defaults().withNoteMaxLength(24)).build();
        assertThat(noteInLink(oneMore, "Order 123")).isEqualTo("O ");
    }

    @Test
    void createAgainKeepsTheFirstNote() {
        CreatedPayment first = service.create("ORD1", AMOUNT, "shop", "Cement");
        assertThat(service.create("ORD1", AMOUNT, "shop", "Other")).isEqualTo(first);
    }

    @Test
    void rejectsNotesWithLineBreaksOrOver500Characters() {
        assertThatThrownBy(() -> service.create("ORD1", AMOUNT, "shop", "a\nb"))
                .isInstanceOf(QrIvoException.class).hasMessageContaining("Note must not contain control");
        assertThatThrownBy(() -> service.create("ORD1", AMOUNT, "shop", "x".repeat(501)))
                .isInstanceOf(QrIvoException.class).hasMessageContaining("max is 500");
    }

    // ---- markPaid ----

    @Test
    void exactAmountInTimeIsPaid() {
        PaymentRequest p = create();
        clock.advance(Duration.ofMinutes(30));      // the last allowed moment
        PaymentRequest paid = service.markPaid(p.reference(), new BigDecimal("499.000"), GATEWAY_WEBHOOK, "pay_1");
        assertThat(paid.status()).isEqualTo(PAID);
        assertThat(paid.paidAt()).isEqualTo(clock.instant());
        assertThat(paid.confirmation()).isEqualTo(new PaymentConfirmation(GATEWAY_WEBHOOK, "pay_1", null));
        assertThat(paid.notifiedAt()).isEqualTo(clock.instant());
        assertThat(paid.pendingNotification()).isNull();
        assertThat(paid.version()).isEqualTo(2);    // paid, then listeners told
        assertThat(stored(p)).isEqualTo(paid);
        assertThat(events.all).containsExactly("paid " + p.id());
    }

    @ParameterizedTest
    @ValueSource(strings = {"498.99", "499.01", "4.99", "49900"})
    void wrongAmountNeedsReview(String amount) {
        PaymentRequest p = create();
        PaymentRequest result = service.markPaid(p.reference(), new BigDecimal(amount), GATEWAY_WEBHOOK, "pay_1");
        assertThat(result.status()).isEqualTo(NEEDS_REVIEW);
        assertThat(result.confirmation()).isNull();
        assertThat(result.reviews()).containsExactly(new PaymentReview(PaymentReview.Reason.AMOUNT_MISMATCH,
                GATEWAY_WEBHOOK, "pay_1", new BigDecimal(amount), clock.instant()));
        assertThat(events.all).containsExactly("review " + p.id());
    }

    @Test
    void latePaymentNeedsReviewWhetherOrNotTheExpiryJobRan() {
        PaymentRequest p = create();
        clock.advance(Duration.ofMinutes(31));
        assertThat(pay(p, "pay_1").reviews()).extracting(PaymentReview::reason)
                .containsExactly(PaymentReview.Reason.LATE_PAYMENT);

        PaymentRequest swept = service.create("ORD2", AMOUNT, "shop").request();
        clock.advance(Duration.ofMinutes(31));
        service.expireOverdue(clock.instant());
        PaymentRequest result = pay(swept, "pay_2");
        assertThat(result.status()).isEqualTo(NEEDS_REVIEW);
        assertThat(result.reviews()).extracting(PaymentReview::reason)
                .containsExactly(PaymentReview.Reason.LATE_PAYMENT);
        assertThat(events.all).containsExactly("review " + p.id(), "expired " + swept.id(), "review " + swept.id());
    }

    @ParameterizedTest
    @EnumSource
    void repeatingTheSameExternalIdChangesNothing(PaymentStatus start) {
        PaymentRequest p = in(start);
        PaymentRequest first = pay(p, "pay_9");
        int after = events.all.size();
        clock.advance(Duration.ofHours(1));
        assertThat(pay(p, "pay_9")).isEqualTo(first);
        assertThat(service.markPaid(p.reference(), BigDecimal.ONE, GATEWAY_API, "pay_9")).isEqualTo(first);
        assertThat(stored(p)).isEqualTo(first);
        assertThat(after).isEqualTo(1);
        assertThat(events.all).hasSize(1);
    }

    @Test
    void secondPaymentKeepsPaidButIsFlagged() {
        PaymentRequest paid = in(PAID);
        PaymentRequest result = service.markPaid(paid.reference(), AMOUNT, BANK_STATEMENT, "utr_2");
        assertThat(result.status()).isEqualTo(PAID);
        assertThat(result.confirmation()).isEqualTo(paid.confirmation());
        assertThat(result.paidAt()).isEqualTo(paid.paidAt());
        assertThat(result.reviews()).extracting(PaymentReview::reason)
                .containsExactly(PaymentReview.Reason.DUPLICATE_PAYMENT);
        assertThat(events.all).containsExactly("review " + paid.id());
    }

    @Test
    void exactPaymentNeverLeavesReviewByItself() {
        PaymentRequest p = in(NEEDS_REVIEW);
        assertThat(pay(p, "pay_2").status()).isEqualTo(NEEDS_REVIEW);
        assertThat(stored(p).reviews()).hasSize(2);
        assertThat(events.all).containsExactly("review " + p.id());
    }

    @Test
    void paymentForACancelledRequestStaysCancelledButIsFlagged() {
        PaymentRequest p = in(CANCELLED);
        PaymentRequest result = pay(p, "pay_1");
        assertThat(result.status()).isEqualTo(CANCELLED);
        assertThat(result.reviews()).extracting(PaymentReview::reason)
                .containsExactly(PaymentReview.Reason.PAID_AFTER_CANCEL);
        assertThat(events.all).containsExactly("review " + p.id());
    }

    @Test
    void markPaidRejectsBadInput() {
        PaymentRequest p = create();
        assertThatThrownBy(() -> service.markPaid("nope", AMOUNT, GATEWAY_WEBHOOK, "pay_1"))
                .isInstanceOf(QrIvoException.class).hasMessage("Unknown payment reference");
        assertThatThrownBy(() -> service.markPaid(null, null, null, " "))
                .isInstanceOfSatisfying(QrIvoException.class, e -> assertThat(e.getErrors()).hasSize(4));
        assertThatThrownBy(() -> service.markPaid(p.reference(), AMOUNT, PaymentSource.ADMIN, "x"))
                .hasMessageContaining("confirmManually");
        assertThatThrownBy(() -> service.markPaid(p.reference(), BigDecimal.ZERO, GATEWAY_WEBHOOK, "pay_1"))
                .isInstanceOf(QrIvoException.class);
        assertThat(stored(p)).isEqualTo(p);
    }

    // ---- confirmManually, cancel, expire: every start status ----

    @ParameterizedTest
    @EnumSource
    void confirmManuallyOnlyFromPendingOrReview(PaymentStatus start) {
        PaymentRequest p = in(start);
        if (start.canBecome(PAID)) {
            PaymentRequest paid = service.confirmManually(p.id(), "Checked by admin");
            assertThat(paid.status()).isEqualTo(PAID);
            assertThat(paid.confirmation())
                    .isEqualTo(new PaymentConfirmation(PaymentSource.ADMIN, null, "Checked by admin"));
            assertThat(paid.reviews()).isEqualTo(p.reviews());
            assertThat(events.all).containsExactly("paid " + p.id());
        } else {
            assertRefused(p, () -> service.confirmManually(p.id(), "Checked by admin"));
        }
    }

    @ParameterizedTest
    @EnumSource
    void cancelOnlyFromPendingOrReview(PaymentStatus start) {
        PaymentRequest p = in(start);
        if (start.canBecome(CANCELLED)) {
            assertThat(service.cancel(p.id()).status()).isEqualTo(CANCELLED);
            assertThat(events.all).isEmpty();
        } else {
            assertRefused(p, () -> service.cancel(p.id()));
        }
    }

    private void assertRefused(PaymentRequest p, Callable<?> action) {
        assertThatThrownBy(action::call).isInstanceOf(QrIvoException.class)
                .hasMessageContaining("A payment that is " + p.status());
        assertThat(stored(p)).isEqualTo(p);
        assertThat(events.all).isEmpty();
    }

    @ParameterizedTest
    @EnumSource
    void expireOverdueTouchesOnlyPending(PaymentStatus start) {
        PaymentRequest p = in(start);
        clock.advance(Duration.ofDays(1));
        List<PaymentRequest> expired = service.expireOverdue(clock.instant());
        if (start == PENDING) {
            assertThat(expired).containsExactly(stored(p));
            assertThat(stored(p).status()).isEqualTo(EXPIRED);
            assertThat(events.all).containsExactly("expired " + p.id());
            assertThat(service.expireOverdue(clock.instant())).isEmpty();
        } else {
            assertThat(expired).isEmpty();
            assertThat(stored(p)).isEqualTo(p);
        }
    }

    @Test
    void expiresOnlyAfterTheExpiryTime() {
        PaymentRequest p = create();
        assertThat(service.expireOverdue(p.expiresAt())).isEmpty();
        assertThat(service.expireOverdue(p.expiresAt().plusMillis(1))).hasSize(1);
    }

    @Test
    void webhookRepeatedAfterAdminAcceptedItIsIgnored() {
        PaymentRequest p = in(NEEDS_REVIEW);
        PaymentRequest confirmed = service.confirmManually(p.id(), "Rest paid in cash");
        assertThat(service.markPaid(p.reference(), BigDecimal.ONE, GATEWAY_WEBHOOK, "pay_1")).isEqualTo(confirmed);
        assertThat(events.all).containsExactly("paid " + p.id());
    }

    @Test
    void unknownIdAndBlankNoteAreRejected() {
        assertThatThrownBy(() -> service.cancel("nope")).hasMessage("Unknown payment ID");
        assertThatThrownBy(() -> service.cancel(null)).hasMessage("Unknown payment ID");
        PaymentRequest p = create();
        assertThatThrownBy(() -> service.confirmManually(p.id(), " ")).hasMessageContaining("Admin note");
    }

    // ---- listener retries ----

    /** Throws on its first calls, then records. */
    private static final class Flaky implements PaymentListener {
        private final Recorder heard = new Recorder();
        private int failures;
        private int calls;

        Flaky(int failures) {
            this.failures = failures;
        }

        private void maybeFail() {
            calls++;
            if (failures-- > 0) {
                throw new IllegalStateException("listener failure made by this test");
            }
        }

        @Override
        public void onPaid(PaymentRequest p) {
            maybeFail();
            heard.onPaid(p);
        }

        @Override
        public void onExpired(PaymentRequest p) {
            maybeFail();
            heard.onExpired(p);
        }

        @Override
        public void onNeedsReview(PaymentRequest p) {
            maybeFail();
            heard.onNeedsReview(p);
        }
    }

    private static final Duration MINUTE = Duration.ofMinutes(1);

    private PaymentRequest payWith(PaymentService s) {
        PaymentRequest p = s.create("ORD1", AMOUNT, "shop").request();
        return s.markPaid(p.reference(), AMOUNT, GATEWAY_WEBHOOK, "pay_1");
    }

    @Test
    void listenerThatThrowsOnceIsCalledAgainAndThenMarkedNotified() {
        Flaky flaky = new Flaky(1);
        PaymentService s = builder().listener(events).listener(flaky).build();
        PaymentRequest paid = payWith(s);
        assertThat(paid.status()).isEqualTo(PAID);
        assertThat(paid.notifiedAt()).isNull();
        assertThat(paid.pendingNotification()).isEqualTo(
                new PendingNotification(Set.of(PaymentEvent.PAID), 1, clock.instant().plus(MINUTE)));
        assertThat(stored(paid)).isEqualTo(paid);

        assertThat(s.redeliverPending(clock.instant())).isEmpty();      // not due yet
        assertThat(flaky.calls).isEqualTo(1);

        clock.advance(MINUTE);
        assertThat(s.redeliverPending(clock.instant())).containsExactly(stored(paid));
        assertThat(stored(paid).notifiedAt()).isEqualTo(clock.instant());
        assertThat(stored(paid).pendingNotification()).isNull();
        assertThat(stored(paid).paidAt()).isEqualTo(paid.paidAt());
        assertThat(flaky.heard.all).containsExactly("paid " + paid.id());
        assertThat(events.all).containsExactly("paid " + paid.id(), "paid " + paid.id());   // told twice

        clock.advance(Duration.ofDays(1));
        assertThat(s.redeliverPending(clock.instant())).isEmpty();
        assertThat(flaky.calls).isEqualTo(2);
    }

    @Test
    void expiredAndReviewEventsAreRedeliveredToo() {
        Flaky flaky = new Flaky(2);
        PaymentService s = builder().listener(flaky).build();
        PaymentRequest expired = s.create("ORD1", AMOUNT, "shop").request();
        clock.advance(Duration.ofMinutes(31));
        s.expireOverdue(clock.instant());
        PaymentRequest review = s.create("ORD2", AMOUNT, "shop").request();
        s.markPaid(review.reference(), BigDecimal.ONE, GATEWAY_WEBHOOK, "pay_1");
        assertThat(flaky.heard.all).isEmpty();
        clock.advance(MINUTE);
        assertThat(s.redeliverPending(clock.instant())).hasSize(2);
        assertThat(flaky.heard.all).containsExactly("expired " + expired.id(), "review " + review.id());
        assertThat(stored(expired).notifiedAt()).isNotNull();
        assertThat(stored(review).notifiedAt()).isNotNull();
    }

    @Test
    void paymentAfterCancelIsRedeliveredButCancellingItselfIsNot() {
        Flaky flaky = new Flaky(1);
        PaymentService s = builder().listener(flaky).build();
        PaymentRequest p = s.create("ORD1", AMOUNT, "shop").request();
        assertThat(s.cancel(p.id()).pendingNotification()).isNull();
        s.markPaid(p.reference(), AMOUNT, GATEWAY_WEBHOOK, "pay_1");
        clock.advance(MINUTE);
        s.redeliverPending(clock.instant());
        assertThat(flaky.heard.all).containsExactly("review " + p.id());
    }

    @Test
    void waitDoublesUpToOneHourAndStopsAfterTheLastAttempt() {
        Flaky flaky = new Flaky(Integer.MAX_VALUE);
        PaymentService s = builder().listener(flaky).build();
        PaymentRequest p = payWith(s);
        List<Long> waits = new ArrayList<>();
        while (stored(p).pendingNotification().nextAttemptAt() != null) {
            Duration wait = Duration.between(clock.instant(), stored(p).pendingNotification().nextAttemptAt());
            waits.add(wait.toMinutes());
            clock.advance(wait.minusMillis(1));
            s.redeliverPending(clock.instant());
            assertThat(flaky.calls).isEqualTo(waits.size());            // 1 ms too early: not called
            clock.advance(Duration.ofMillis(1));
            assertThat(s.redeliverPending(clock.instant())).isEmpty();
            assertThat(flaky.calls).isEqualTo(waits.size() + 1);
        }
        assertThat(waits).containsExactly(1L, 2L, 4L, 8L, 16L, 32L, 60L, 60L, 60L);
        assertThat(flaky.calls).isEqualTo(10);
        assertThat(stored(p).status()).isEqualTo(PAID);
        assertThat(stored(p).notifiedAt()).isNull();
        assertThat(stored(p).pendingNotification()).isEqualTo(
                new PendingNotification(Set.of(PaymentEvent.PAID), 10, null));
        clock.advance(Duration.ofDays(30));
        assertThat(s.redeliverPending(clock.instant())).isEmpty();
        assertThat(flaky.calls).isEqualTo(10);
    }

    @Test
    void retriesAreConfigurable() {
        Flaky flaky = new Flaky(Integer.MAX_VALUE);
        PaymentService s = builder().listener(flaky).listenerRetries(2, Duration.ofSeconds(5)).build();
        payWith(s);
        clock.advance(Duration.ofSeconds(5));
        s.redeliverPending(clock.instant());
        clock.advance(Duration.ofDays(1));
        s.redeliverPending(clock.instant());
        assertThat(flaky.calls).isEqualTo(2);
        assertThatThrownBy(() -> builder().listenerRetries(0, Duration.ZERO).build())
                .isInstanceOfSatisfying(QrIvoException.class, e -> assertThat(e.getErrors()).hasSize(2));
        assertThatThrownBy(() -> builder().listenerRetries(101, Duration.ofHours(2)).build())
                .isInstanceOfSatisfying(QrIvoException.class, e -> assertThat(e.getErrors()).hasSize(2));
    }

    @Test
    void missedOnPaidIsStillDeliveredAfterASecondPaymentArrived() {
        Flaky flaky = new Flaky(1);
        PaymentService s = builder().listener(flaky).build();
        PaymentRequest p = payWith(s);
        PaymentRequest flagged = s.markPaid(p.reference(), AMOUNT, GATEWAY_WEBHOOK, "pay_2");
        assertThat(flaky.heard.all).containsExactly("review " + p.id());
        assertThat(flagged.notifiedAt()).isNull();
        assertThat(flagged.pendingNotification().events()).containsExactly(PaymentEvent.PAID);
        clock.advance(MINUTE);
        s.redeliverPending(clock.instant());
        assertThat(flaky.heard.all).containsExactly("review " + p.id(), "paid " + p.id());
        assertThat(stored(p).notifiedAt()).isNotNull();
    }

    @Test
    void acceptedReviewIsNotDeliveredAfterTheAdminConfirmedIt() {
        Flaky flaky = new Flaky(2);
        PaymentService s = builder().listener(flaky).build();
        PaymentRequest p = s.create("ORD1", AMOUNT, "shop").request();
        s.markPaid(p.reference(), BigDecimal.ONE, GATEWAY_WEBHOOK, "pay_1");
        s.confirmManually(p.id(), "Rest paid in cash");
        clock.advance(MINUTE);
        s.redeliverPending(clock.instant());
        assertThat(flaky.heard.all).containsExactly("paid " + p.id());
    }

    @Test
    void eventIsDeliveredEvenIfTheServerStoppedBeforeTheListenersRan() {
        // An Error is not caught, like a server that dies between storing the payment and the call.
        PaymentService dying = builder().listener(new PaymentListener() {
            @Override
            public void onPaid(PaymentRequest payment) {
                throw new AssertionError("server stopped");
            }
        }).build();
        PaymentRequest p = create();
        assertThatThrownBy(() -> dying.markPaid(p.reference(), AMOUNT, GATEWAY_WEBHOOK, "pay_1"))
                .isInstanceOf(AssertionError.class);
        assertThat(stored(p).status()).isEqualTo(PAID);
        clock.advance(MINUTE);
        assertThat(service.redeliverPending(clock.instant())).hasSize(1);
        assertThat(events.all).containsExactly("paid " + p.id());
    }

    @Test
    void fiftySchedulersRedeliverOnce() throws Exception {
        PaymentRequest p = payWith(builder().listener(new Flaky(1)).build());
        clock.advance(MINUTE);
        atOnce(i -> () -> {
            service.redeliverPending(clock.instant());
            return null;
        });
        assertThat(events.all).containsExactly("paid " + p.id());
        assertThat(stored(p).notifiedAt()).isNotNull();
    }

    // ---- listeners and settings ----

    @Test
    void aFailingListenerStopsNeitherThePaymentNorOtherListeners() {
        Recorder second = new Recorder();
        PaymentService failing = builder().listener(new PaymentListener() {
            @Override
            public void onPaid(PaymentRequest payment) {
                throw new IllegalStateException("listener failure made by this test");
            }
        }).listener(second).build();
        PaymentRequest p = failing.create("ORD1", AMOUNT, "shop").request();
        assertThat(failing.markPaid(p.reference(), AMOUNT, GATEWAY_WEBHOOK, "pay_1").status()).isEqualTo(PAID);
        assertThat(second.all).containsExactly("paid " + p.id());
    }

    @Test
    void badSettingsFailWhenBuilding() {
        assertThatThrownBy(() -> builder().expiry(Duration.ZERO).build())
                .isInstanceOf(QrIvoException.class).hasMessageContaining("Expiry");
        assertThatThrownBy(() -> builder().expiry(Duration.ofSeconds(Long.MAX_VALUE)).build())
                .isInstanceOf(QrIvoException.class).hasMessageContaining("Expiry");
        assertThatThrownBy(() -> builder().limits(UpiValidator.Limits.defaults().withNoteMaxLength(21)).build())
                .isInstanceOf(QrIvoException.class).hasMessageContaining("only 21");
    }

    @Test
    void aBrokenStoreFailsInsteadOfLoopingForever() {
        PaymentStore stuck = new PaymentStore() {
            @Override public boolean save(PaymentRequest r) { return store.save(r); }
            @Override public Optional<PaymentRequest> findById(String id) { return store.findById(id); }
            @Override public Optional<PaymentRequest> findByReference(String r) { return store.findByReference(r); }
            @Override public List<PaymentRequest> findByOrderId(String id) { return store.findByOrderId(id); }
            @Override public List<PaymentRequest> findPendingExpiredBefore(Instant i) { return List.of(); }
            @Override public List<PaymentRequest> findNotificationsDue(Instant i) { return List.of(); }
            @Override public List<PaymentRequest> findPendingWithGatewayQr() { return List.of(); }
            @Override public boolean transition(String id, PaymentStatus s, long v, PaymentRequest u) { return false; }
        };
        PaymentRequest p = create();
        PaymentService broken = PaymentService.builder(stuck, id -> Optional.ofNullable(PAYEES.get(id)))
                .clock(clock).listener(events).build();
        assertThatThrownBy(() -> broken.cancel(p.id())).isInstanceOf(IllegalStateException.class);
        assertThat(events.all).isEmpty();
    }

    // ---- 50 threads at once ----

    @Test
    void fiftyThreadsWithTheSamePaymentMarkItPaidOnce() throws Exception {
        PaymentRequest p = create();
        List<PaymentRequest> results = atOnce(i -> () -> pay(p, "pay_1"));
        assertThat(results).allMatch(r -> r.status() == PAID);
        assertThat(stored(p).status()).isEqualTo(PAID);
        assertThat(stored(p).reviews()).isEmpty();
        assertThat(stored(p).version()).isEqualTo(2);
        assertThat(events.all).containsExactly("paid " + p.id());
    }

    @Test
    void fiftyThreadsWithDifferentPaymentsMarkItPaidOnceAndFlagTheRest() throws Exception {
        PaymentRequest p = create();
        atOnce(i -> () -> pay(p, "pay_" + i));
        PaymentRequest result = stored(p);
        assertThat(result.status()).isEqualTo(PAID);
        Set<String> recorded = new HashSet<>(result.reviews().stream().map(PaymentReview::externalId).toList());
        assertThat(recorded).hasSize(49).doesNotContain(result.confirmation().externalId());
        assertThat(events.all).filteredOn(e -> e.startsWith("paid")).hasSize(1);
        assertThat(events.all).filteredOn(e -> e.startsWith("review")).hasSize(49);
        assertThat(result.notifiedAt()).isNotNull();
        assertThat(result.pendingNotification()).isNull();
    }

    @Test
    void fiftyThreadsCreatingForOneOrderGetTheSameRequest() throws Exception {
        List<PaymentRequest> results = atOnce(i -> this::create);
        assertThat(new HashSet<>(results)).hasSize(1);
        assertThat(store.findByOrderId("ORD1")).hasSize(1);
    }

    @Test
    void payingAndCancellingAtOnceHasOneWinner() throws Exception {
        PaymentRequest p = create();
        atOnce(i -> () -> {
            try {
                return i % 2 == 0 ? pay(p, "pay_1") : service.cancel(p.id());
            } catch (QrIvoException lostToTheOther) {
                return null;
            }
        });
        PaymentRequest result = stored(p);
        if (result.status() == PAID) {
            assertThat(events.all).containsExactly("paid " + p.id());
            assertThat(result.reviews()).isEmpty();
        } else {
            assertThat(result.status()).isEqualTo(CANCELLED);
            assertThat(events.all).containsExactly("review " + p.id());
            assertThat(result.reviews()).hasSize(1);
        }
    }

    private static List<PaymentRequest> atOnce(IntFunction<Callable<PaymentRequest>> task) throws Exception {
        int threads = 50;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            CountDownLatch ready = new CountDownLatch(threads);
            CountDownLatch go = new CountDownLatch(1);
            List<Future<PaymentRequest>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                Callable<PaymentRequest> work = task.apply(i);
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    return work.call();
                }));
            }
            ready.await();
            go.countDown();
            List<PaymentRequest> results = new ArrayList<>();
            for (Future<PaymentRequest> future : futures) {
                results.add(future.get());
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    private static final class Recorder implements PaymentListener {
        private final List<String> all = new CopyOnWriteArrayList<>();

        void clear() {
            all.clear();
        }

        @Override
        public void onPaid(PaymentRequest p) {
            assertThat(p.status()).isEqualTo(PAID);
            all.add("paid " + p.id());
        }

        @Override
        public void onExpired(PaymentRequest p) {
            assertThat(p.status()).isEqualTo(EXPIRED);
            all.add("expired " + p.id());
        }

        @Override
        public void onNeedsReview(PaymentRequest p) {
            assertThat(p.reviews()).isNotEmpty();
            all.add("review " + p.id());
        }
    }

    private static final class FakeClock extends Clock {
        private volatile Instant now = Instant.parse("2027-01-10T10:00:00Z");

        void advance(Duration by) {
            now = now.plus(by);
        }

        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }
}
