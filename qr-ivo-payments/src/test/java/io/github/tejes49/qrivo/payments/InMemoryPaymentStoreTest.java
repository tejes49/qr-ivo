package io.github.tejes49.qrivo.payments;

import io.github.tejes49.qrivo.core.QrIvoException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;

import static io.github.tejes49.qrivo.payments.PaymentStatus.PENDING;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class InMemoryPaymentStoreTest {

    private static final Instant T0 = Instant.parse("2027-01-10T10:00:00Z");
    private final PaymentStore store = new InMemoryPaymentStore();

    private static PaymentRequest pending(String id, String orderId, String reference) {
        return PaymentRequest.pending(id, orderId, "shop", BigDecimal.TEN, reference, null, T0, T0.plusSeconds(60));
    }

    @Test
    void savesAndFinds() {
        PaymentRequest request = pending("id1", "ORD1", "REF1");
        assertThat(store.save(request)).isTrue();
        assertThat(store.findById("id1")).contains(request);
        assertThat(store.findByReference("REF1")).contains(request);
        assertThat(store.findByOrderId("ORD1")).containsExactly(request);
        assertThat(store.findById("nope")).isEmpty();
        assertThat(store.findByReference("nope")).isEmpty();
        assertThat(store.findByOrderId("nope")).isEmpty();
    }

    @Test
    void refusesTakenIdReferenceAndSecondPendingForOrder() {
        store.save(pending("id1", "ORD1", "REF1"));
        assertThat(store.save(pending("id1", "ORD2", "REF2"))).isFalse();
        assertThat(store.save(pending("id2", "ORD2", "REF1"))).isFalse();
        assertThat(store.save(pending("id2", "ORD1", "REF2"))).isFalse();
        assertThat(store.save(pending("id2", "ORD2", "REF2"))).isTrue();
    }

    @Test
    void allowsNewRequestForOrderOnceTheOldOneIsCancelled() {
        PaymentRequest first = pending("id1", "ORD1", "REF1");
        store.save(first);
        store.transition("id1", PENDING, 0, first.cancelled());
        PaymentRequest second = pending("id2", "ORD1", "REF2");
        assertThat(store.save(second)).isTrue();
        assertThat(store.findByOrderId("ORD1")).containsExactly(first.cancelled(), second);
    }

    @Test
    void findsOnlyPendingRequestsThatAreOverdue() {
        PaymentRequest request = pending("id1", "ORD1", "REF1");
        store.save(request);
        assertThat(store.findPendingExpiredBefore(request.expiresAt())).isEmpty();
        assertThat(store.findPendingExpiredBefore(request.expiresAt().plusMillis(1))).containsExactly(request);
        store.transition("id1", PENDING, 0, request.expired(T0.plusSeconds(120)));
        assertThat(store.findPendingExpiredBefore(Instant.MAX)).isEmpty();
    }

    @Test
    void transitionSucceedsOnlyForTheExpectedStatusAndVersion() {
        PaymentRequest request = pending("id1", "ORD1", "REF1");
        assertThat(store.transition("id1", PENDING, 0, request.expired(T0.plusSeconds(120)))).isFalse();
        store.save(request);
        assertThat(store.transition("id1", PENDING, 0, request.expired(T0.plusSeconds(120)))).isTrue();
        assertThat(store.transition("id1", PENDING, 0, request.cancelled())).isFalse();
        assertThat(store.findById("id1")).contains(request.expired(T0.plusSeconds(120)));
    }

    @Test
    void findsNotificationsOnlyWhenTheirNextAttemptIsDue() {
        PaymentRequest request = pending("id1", "ORD1", "REF1");
        store.save(request);
        assertThat(store.findNotificationsDue(Instant.MAX)).isEmpty();
        PaymentRequest expired = request.expired(T0.plusSeconds(120));
        store.transition("id1", PENDING, 0, expired);
        assertThat(store.findNotificationsDue(T0.plusSeconds(119))).isEmpty();
        assertThat(store.findNotificationsDue(T0.plusSeconds(120))).containsExactly(expired);
        PaymentRequest lastAttempt = expired.nextAttempt(null);
        store.transition("id1", PaymentStatus.EXPIRED, 1, lastAttempt);
        assertThat(store.findNotificationsDue(Instant.MAX)).isEmpty();
        assertThat(store.findById("id1")).contains(lastAttempt);
    }

    @Test
    void findsPendingRequestsWithAGatewayQr() {
        PaymentRequest without = pending("id1", "ORD1", "REF1");
        PaymentRequest with = pending("id2", "ORD2", "REF2");
        store.save(without);
        store.save(with);
        assertThat(store.findPendingWithGatewayQr()).isEmpty();
        PaymentRequest attached = with.withGatewayQr(
                new GatewayQr("qr_1", "upi://pay?pa=a@b", null, T0.plusSeconds(30)));
        store.transition("id2", PENDING, 0, attached);
        assertThat(store.findPendingWithGatewayQr()).containsExactly(attached);
        store.transition("id2", PENDING, 1, attached.cancelled());
        assertThat(store.findPendingWithGatewayQr()).isEmpty();
    }

    @Test
    void transitionRejectsForbiddenMoves() {
        PaymentRequest request = pending("id1", "ORD1", "REF1");
        store.save(request);
        assertThatThrownBy(() -> store.transition("id1", PaymentStatus.CANCELLED, 0, request.expired(T0.plusSeconds(120))))
                .isInstanceOf(QrIvoException.class).hasMessageContaining("CANCELLED can't become EXPIRED");
        assertThatThrownBy(() -> store.transition("other", PENDING, 0, request.expired(T0.plusSeconds(120))))
                .isInstanceOf(QrIvoException.class);
        assertThatThrownBy(() -> store.transition("id1", PENDING, 5, request.expired(T0.plusSeconds(120))))
                .isInstanceOf(QrIvoException.class);
        assertThat(store.findById("id1")).contains(request);
    }
}
