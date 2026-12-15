package io.github.tejes49.qrivo.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import io.github.tejes49.qrivo.core.UpiValidator.Limits;
import java.math.BigDecimal;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** The limit profiles and configurable limits added in 0.2.0. */
class UpiLimitsTest {

    private static UpiPayment.Builder base() {
        return UpiPayment.builder().payeeVpa("shop@okaxis").payeeName("Shop").transactionRef("R1");
    }

    // ---------- Profiles ----------

    @Test
    void strictHasTheVersion010Values() {
        assertThat(Limits.strict()).isEqualTo(new Limits(null, 50, 99, 35, 35, 256, 20));
    }

    @Test
    void defaultIsTheSameAsStrict() {
        assertThat(Limits.defaults()).isEqualTo(Limits.strict());
    }

    @Test
    void lenientOnlyAllowsLongerNotes() {
        assertThat(Limits.lenient()).isEqualTo(Limits.strict().withNoteMaxLength(80));
        assertThat(base().note("n".repeat(80)).limits(Limits.lenient()).build()).isNotNull();
        assertThatThrownBy(() -> base().note("n".repeat(81)).limits(Limits.lenient()).build())
                .hasMessage("Note is 81 chars; max is 80");
    }

    @Test
    void twoArgumentConstructorUsesDefaultsForTheRest() {
        assertThat(new Limits(BigDecimal.TEN, 60))
                .isEqualTo(Limits.defaults().withMaxAmount(BigDecimal.TEN).withNoteMaxLength(60));
    }

    static Stream<Limits> everyProfileAsLooseAsPossible() {
        return Stream.of(Limits.strict(), Limits.defaults(), Limits.lenient())
                .flatMap(l -> Stream.of(l, l.withMaxAmount(new BigDecimal("1E+12"))));
    }

    @ParameterizedTest
    @MethodSource("everyProfileAsLooseAsPossible")
    void noProfileCanTurnOffTheAbsoluteAmountCap(Limits limits) {
        assertThatThrownBy(() -> base().amount(new BigDecimal("100000000")).limits(limits).build())
                .hasMessage("Amount 100000000 is too large; max is 99999999.99");
    }

    // ---------- Each length limit ----------

    static Stream<Arguments> lengthLimits() {
        return Stream.of(
                limit("Payee name", 99, Limits::withPayeeNameMaxLength, n -> base().payeeName("x".repeat(n))),
                limit("Note", 50, Limits::withNoteMaxLength, n -> base().note("x".repeat(n))),
                limit("Transaction ref", 35, Limits::withTransactionRefMaxLength,
                        n -> base().transactionRef("x".repeat(n))),
                limit("Transaction ID", 35, Limits::withTransactionIdMaxLength,
                        n -> base().transactionId("x".repeat(n))),
                limit("Reference URL", 256, Limits::withReferenceUrlMaxLength,
                        n -> base().referenceUrl("https://a.in/" + "x".repeat(n - 13))),
                limit("Merchant ID", 20, Limits::withMerchantIdMaxLength, n -> base().merchantId("x".repeat(n))),
                limit("Store ID", 20, Limits::withMerchantIdMaxLength, n -> base().storeId("x".repeat(n))),
                limit("Terminal ID", 20, Limits::withMerchantIdMaxLength, n -> base().terminalId("x".repeat(n))));
    }

    private static Arguments limit(String label, int max, BiFunction<Limits, Integer, Limits> wither,
                                   Function<Integer, UpiPayment.Builder> withLength) {
        return Arguments.of(label, max, wither, withLength);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("lengthLimits")
    void lengthLimitHasADefaultAndCanBeRaisedOrLowered(String label, int max,
            BiFunction<Limits, Integer, Limits> wither, Function<Integer, UpiPayment.Builder> withLength) {
        assertThat(withLength.apply(max).build()).isNotNull();
        assertThatThrownBy(() -> withLength.apply(max + 1).build())
                .hasMessage(label + " is " + (max + 1) + " chars; max is " + max);

        Limits raised = wither.apply(Limits.defaults(), max + 1);
        assertThat(withLength.apply(max + 1).limits(raised).build()).isNotNull();

        Limits lowered = wither.apply(Limits.defaults(), max - 1);
        assertThatThrownBy(() -> withLength.apply(max).limits(lowered).build())
                .hasMessage(label + " is " + max + " chars; max is " + (max - 1));
    }

    @Test
    void withersChangeOnlyTheirOwnValue() {
        Limits all = Limits.defaults().withMaxAmount(BigDecimal.TEN).withNoteMaxLength(1)
                .withPayeeNameMaxLength(2).withTransactionRefMaxLength(3).withTransactionIdMaxLength(4)
                .withReferenceUrlMaxLength(5).withMerchantIdMaxLength(6);

        assertThat(all).isEqualTo(new Limits(BigDecimal.TEN, 1, 2, 3, 4, 5, 6));
    }

    @Test
    void invalidLimitsAreAllReportedTogether() {
        assertThat(catchThrowableOfType(QrIvoException.class,
                () -> new Limits(BigDecimal.ZERO, 0, 0, 0, 0, 0, -1)).getErrors()).containsExactly(
                "Max amount must be greater than 0, but was 0",
                "Note max length must be at least 1, but was 0",
                "Payee name max length must be at least 1, but was 0",
                "Transaction ref max length must be at least 1, but was 0",
                "Transaction ID max length must be at least 1, but was 0",
                "Reference URL max length must be at least 1, but was 0",
                "Merchant ID max length must be at least 1, but was -1");
    }

    @Test
    void payeeNameErrorsUsesTheGivenLimits() {
        assertThat(UpiValidator.payeeNameErrors("x".repeat(100))).hasSize(1);
        assertThat(UpiValidator.payeeNameErrors("x".repeat(100), Limits.defaults().withPayeeNameMaxLength(100)))
                .isEmpty();
    }
}
