package io.github.tejes49.qrivo.payments;

import io.github.tejes49.qrivo.core.QrIvoException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PaymentRequestTest {

    private static final Instant T0 = Instant.parse("2027-01-10T10:00:00Z");
    private static final PaymentConfirmation WEBHOOK =
            new PaymentConfirmation(PaymentSource.GATEWAY_WEBHOOK, "pay_1", null);
    private static final PaymentReview REVIEW = new PaymentReview(PaymentReview.Reason.LATE_PAYMENT,
            PaymentSource.GATEWAY_WEBHOOK, "pay_1", new BigDecimal("499"), T0);

    private static PaymentRequest request(PaymentStatus status, Instant paidAt,
                                          PaymentConfirmation by, List<PaymentReview> reviews) {
        return new PaymentRequest("id1", "ORD1", "shop", new BigDecimal("499"), "INR", "REF1", null, null,
                status, T0, T0.plusSeconds(60), paidAt, by, reviews, null, null, 0);
    }

    private static PaymentRequest withAmount(String amount) {
        return PaymentRequest.pending("id1", "ORD1", "shop", new BigDecimal(amount), "REF1", null, T0,
                T0.plusSeconds(60));
    }

    @Test
    void reportsEveryProblemTogether() {
        assertThatThrownBy(() -> new PaymentRequest("a b", " ", "x@upi", null, "USD", "R-1", "a\nb", null,
                null, T0, T0, null, null, null, null, null, -1))
                .isInstanceOfSatisfying(QrIvoException.class,
                        e -> assertThat(e.getErrors()).hasSize(10));
    }

    @Test
    void amountAlwaysHasTwoDecimals() {
        assertThat(withAmount("499").amount().toString()).isEqualTo("499.00");
        assertThat(withAmount("1E+3").amount().toString()).isEqualTo("1000.00");
        assertThat(withAmount("10.500").amount().toString()).isEqualTo("10.50");
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "10.999", "100000000", "1E+999999999", "1E-999999999"})
    void rejectsBadAmounts(String amount) {
        assertThatThrownBy(() -> withAmount(amount)).isInstanceOf(QrIvoException.class)
                .hasMessageContaining("Amount").hasMessageNotContaining("null");
    }

    @Test
    void paidNeedsTimeAndConfirmation() {
        assertThatCode(() -> request(PaymentStatus.PAID, T0, WEBHOOK, null)).doesNotThrowAnyException();
        assertThatThrownBy(() -> request(PaymentStatus.PAID, null, WEBHOOK, null))
                .isInstanceOf(QrIvoException.class);
        assertThatThrownBy(() -> request(PaymentStatus.PAID, T0, null, null))
                .isInstanceOf(QrIvoException.class);
    }

    @ParameterizedTest
    @EnumSource(mode = EnumSource.Mode.EXCLUDE, names = "PAID")
    void onlyPaidMayHaveTimeOrConfirmation(PaymentStatus status) {
        List<PaymentReview> reviews = status == PaymentStatus.NEEDS_REVIEW ? List.of(REVIEW) : List.of();
        assertThatCode(() -> request(status, null, null, reviews)).doesNotThrowAnyException();
        assertThatThrownBy(() -> request(status, T0, null, reviews)).isInstanceOf(QrIvoException.class);
        assertThatThrownBy(() -> request(status, null, WEBHOOK, reviews)).isInstanceOf(QrIvoException.class);
    }

    @Test
    void reviewsMustFitTheStatus() {
        assertThatThrownBy(() -> request(PaymentStatus.NEEDS_REVIEW, null, null, List.of()))
                .isInstanceOf(QrIvoException.class);
        assertThatThrownBy(() -> request(PaymentStatus.PENDING, null, null, List.of(REVIEW)))
                .isInstanceOf(QrIvoException.class);
        assertThatThrownBy(() -> request(PaymentStatus.EXPIRED, null, null, List.of(REVIEW)))
                .isInstanceOf(QrIvoException.class);
    }

    @Test
    void notificationStateMustFitTheStatus() {
        PaymentRequest paid = withAmount("1").paid(WEBHOOK, T0, T0.plusSeconds(60));
        assertThat(paid.pendingNotification())
                .isEqualTo(new PendingNotification(Set.of(PaymentEvent.PAID), 1, T0.plusSeconds(60)));
        assertThat(paid.notifiedAt()).isNull();
        PaymentRequest told = paid.delivered(Set.of(PaymentEvent.PAID), paid, T0);
        assertThat(told.notifiedAt()).isEqualTo(T0);
        assertThat(told.pendingNotification()).isNull();

        assertThatThrownBy(() -> withNotification(PaymentStatus.PENDING, T0, null))
                .isInstanceOf(QrIvoException.class).hasMessageContaining("Notified time");
        assertThatThrownBy(() -> withNotification(PaymentStatus.EXPIRED, T0, pendingEvent(PaymentEvent.EXPIRED)))
                .isInstanceOf(QrIvoException.class).hasMessageContaining("Notified time");
        for (PaymentEvent wrong : List.of(PaymentEvent.PAID, PaymentEvent.NEEDS_REVIEW)) {
            assertThatThrownBy(() -> withNotification(PaymentStatus.EXPIRED, null, pendingEvent(wrong)))
                    .isInstanceOf(QrIvoException.class).hasMessageContaining("don't fit");
        }
        assertThatThrownBy(() -> new PendingNotification(Set.of(), 0, null))
                .isInstanceOfSatisfying(QrIvoException.class, e -> assertThat(e.getErrors()).hasSize(2));
    }

    private static PendingNotification pendingEvent(PaymentEvent event) {
        return new PendingNotification(Set.of(event), 1, null);
    }

    private static PaymentRequest withNotification(PaymentStatus status, Instant notifiedAt,
                                                   PendingNotification pending) {
        return new PaymentRequest("id1", "ORD1", "shop", BigDecimal.ONE, "INR", "REF1", null, null, status,
                T0, T0.plusSeconds(60), null, null, null, notifiedAt, pending, 1);
    }

    @Test
    void gatewayQrNeedsSafeContentOrImage() {
        assertThatCode(() -> new GatewayQr("qr_1", null, "https://example.com/qr", T0)).doesNotThrowAnyException();
        assertThatCode(() -> new GatewayQr("qr_1", "upi://pay?pa=x@y", " ", T0)).doesNotThrowAnyException();
        assertThatThrownBy(() -> new GatewayQr("qr_1", "javascript:alert(1)", "http://example.com", null))
                .isInstanceOfSatisfying(QrIvoException.class, e -> assertThat(e.getErrors()).hasSize(3));
        assertThatThrownBy(() -> new GatewayQr(" ", null, null, T0))
                .isInstanceOfSatisfying(QrIvoException.class, e -> assertThat(e.getErrors()).hasSize(2));
    }

    @Test
    void canBePaidUpToAndIncludingTheExpiryTime() {
        PaymentRequest request = withAmount("1");
        assertThat(request.isOverdue(request.expiresAt())).isFalse();
        assertThat(request.isOverdue(request.expiresAt().plusMillis(1))).isTrue();
    }

    @Test
    void adminConfirmationNeedsANoteAndOthersAnExternalId() {
        assertThatThrownBy(() -> new PaymentConfirmation(PaymentSource.ADMIN, null, " "))
                .hasMessageContaining("Admin note must not be blank");
        assertThatThrownBy(() -> new PaymentConfirmation(PaymentSource.ADMIN, "x", "ok"))
                .isInstanceOf(QrIvoException.class);
        assertThatThrownBy(() -> new PaymentConfirmation(PaymentSource.GATEWAY_API, null, null))
                .hasMessageContaining("External ID must not be blank");
        assertThatThrownBy(() -> new PaymentConfirmation(PaymentSource.GATEWAY_API, "x", "ok"))
                .isInstanceOf(QrIvoException.class);
        assertThatThrownBy(() -> new PaymentConfirmation(null, "x", null))
                .isInstanceOf(QrIvoException.class);
    }
}
