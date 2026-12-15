package io.github.tejes49.qrivo.payments;

import io.github.tejes49.qrivo.core.QrIvoException;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static io.github.tejes49.qrivo.payments.PaymentStatus.CANCELLED;
import static io.github.tejes49.qrivo.payments.PaymentStatus.EXPIRED;
import static io.github.tejes49.qrivo.payments.PaymentStatus.NEEDS_REVIEW;
import static io.github.tejes49.qrivo.payments.PaymentStatus.PAID;
import static io.github.tejes49.qrivo.payments.PaymentStatus.PENDING;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PaymentStatusTest {

    private static final Map<PaymentStatus, Set<PaymentStatus>> ALLOWED = Map.of(
            PENDING, Set.of(PAID, EXPIRED, CANCELLED, NEEDS_REVIEW),
            EXPIRED, Set.of(NEEDS_REVIEW),
            NEEDS_REVIEW, Set.of(PAID, CANCELLED),
            PAID, Set.of(),
            CANCELLED, Set.of());

    static Stream<Arguments> everyPair() {
        return Arrays.stream(PaymentStatus.values()).flatMap(from ->
                Arrays.stream(PaymentStatus.values()).map(to -> Arguments.of(from, to)));
    }

    @ParameterizedTest(name = "{0} -> {1}")
    @MethodSource("everyPair")
    void everyTransitionIsAllowedOrThrows(PaymentStatus from, PaymentStatus to) {
        boolean allowed = ALLOWED.get(from).contains(to);
        assertThat(from.canBecome(to)).isEqualTo(allowed);
        if (allowed) {
            from.requireCanBecome(to);
        } else {
            assertThatThrownBy(() -> from.requireCanBecome(to)).isInstanceOf(QrIvoException.class)
                    .hasMessage("A payment that is " + from + " can't become " + to);
        }
    }

    @ParameterizedTest
    @EnumSource
    void finalMeansNoWayOut(PaymentStatus status) {
        assertThat(status.isFinal()).isEqualTo(ALLOWED.get(status).isEmpty());
    }
}
