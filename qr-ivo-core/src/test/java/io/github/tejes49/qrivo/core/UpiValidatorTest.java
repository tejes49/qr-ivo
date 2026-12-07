package io.github.tejes49.qrivo.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class UpiValidatorTest {

    private static UpiPayment.Builder valid() {
        return UpiPayment.builder()
                .payeeVpa("shop@okaxis")
                .payeeName("Tejes Store")
                .amount(new BigDecimal("499"))
                .note("Order 123")
                .transactionRef("ORD123");
    }

    private static QrIvoException failure(UpiPayment.Builder builder) {
        return catchThrowableOfType(QrIvoException.class, builder::build);
    }

    @Test
    void validPaymentBuilds() {
        UpiPayment p = valid().merchantCode("5411").build();

        assertThat(p.payeeVpa()).isEqualTo("shop@okaxis");
        assertThat(p.payeeName()).isEqualTo("Tejes Store");
        assertThat(p.amount()).isEqualByComparingTo("499");
        assertThat(p.note()).isEqualTo("Order 123");
        assertThat(p.transactionRef()).isEqualTo("ORD123");
        assertThat(p.merchantCode()).isEqualTo("5411");
    }

    @Test
    void onlyRequiredFieldsIsValid() {
        UpiPayment p = UpiPayment.builder().payeeVpa("shop@okaxis").payeeName("Shop").build();

        assertThat(p.amount()).isNull();
        assertThat(p.note()).isNull();
        assertThat(p.transactionRef()).isNull();
        assertThat(p.merchantCode()).isNull();
    }

    @Test
    void exceptionIsAnIllegalArgumentException() {
        assertThatThrownBy(() -> valid().payeeVpa("bad").build())
                .isInstanceOf(QrIvoException.class)
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Nested
    class PayeeVpa {

        @ParameterizedTest
        @ValueSource(strings = {"shop@okaxis", "a.b-c_d@ybl", "9876543210@paytm", "AB@sbi"})
        void acceptsValidIds(String vpa) {
            assertThat(valid().payeeVpa(vpa).build().payeeVpa()).isEqualTo(vpa);
        }

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {"   "})
        void rejectsBlank(String vpa) {
            assertThat(failure(valid().payeeVpa(vpa)).getErrors())
                    .containsExactly("Payee UPI ID must not be blank");
        }

        @ParameterizedTest
        @ValueSource(strings = {"shop@", "@okaxis", "shopokaxis", "s@okaxis", "shop@o",
                "shop@ok.axis", "shop@@okaxis", "sh op@okaxis", "shop@okaxis ", "shop!@okaxis"})
        void rejectsBadFormat(String vpa) {
            assertThat(failure(valid().payeeVpa(vpa)).getErrors())
                    .containsExactly("Invalid UPI ID '" + vpa + "': expected format name@bank");
        }
    }

    @Nested
    class PayeeName {

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {"  "})
        void rejectsBlank(String name) {
            assertThat(failure(valid().payeeName(name)).getErrors())
                    .containsExactly("Payee name must not be blank");
        }

        @Test
        void acceptsExactly99Chars() {
            assertThat(valid().payeeName("x".repeat(99)).build().payeeName()).hasSize(99);
        }

        @Test
        void rejectsOver99Chars() {
            assertThat(failure(valid().payeeName("x".repeat(100))).getErrors())
                    .containsExactly("Payee name is 100 chars; max is 99");
        }

        @Test
        void countsUnicodeCharactersNotUtf16Units() {
            // 99 Tamil letters (each one code point) is fine
            assertThat(valid().payeeName("த".repeat(99)).build()).isNotNull();
        }
    }

    @Nested
    class Amount {

        @Test
        void nullIsAllowed() {
            assertThat(valid().amount(null).build().amount()).isNull();
        }

        @Test
        void zeroIsRejected() {
            assertThat(failure(valid().amount(BigDecimal.ZERO)).getErrors())
                    .containsExactly("Amount must be greater than 0, but was 0");
        }

        @Test
        void negativeIsRejected() {
            assertThat(failure(valid().amount(new BigDecimal("-1"))).getErrors())
                    .containsExactly("Amount must be greater than 0, but was -1");
        }

        @Test
        void threeDecimalPlacesIsRejected() {
            assertThat(failure(valid().amount(new BigDecimal("10.999"))).getErrors())
                    .containsExactly("Amount 10.999 has 3 decimal places; max is 2 (paise)");
        }

        @ParameterizedTest
        @ValueSource(strings = {"1", "0.01", "10.5", "10.50", "10.500", "499.00", "1E+3", "100000"})
        void acceptsValidAmounts(String amount) {
            assertThat(valid().amount(new BigDecimal(amount)).build().amount())
                    .isEqualByComparingTo(amount);
        }

        @Test
        void maxAmountIsEnforcedWhenSet() {
            UpiValidator.Limits limits = UpiValidator.Limits.defaults()
                    .withMaxAmount(new BigDecimal("100000.00"));

            assertThat(valid().amount(new BigDecimal("100000")).limits(limits).build()).isNotNull();
            assertThat(failure(valid().amount(new BigDecimal("100000.01")).limits(limits)).getErrors())
                    .containsExactly("Amount 100000.01 is more than the maximum allowed 100000.00");
        }

        @Test
        void noMaxAmountByDefault() {
            assertThat(valid().amount(new BigDecimal("99999999")).build()).isNotNull();
        }

        @Test
        void absoluteMaxAmountAlwaysApplies() {
            assertThat(valid().amount(new BigDecimal("99999999.99")).build()).isNotNull();
            assertThat(failure(valid().amount(new BigDecimal("100000000"))).getErrors())
                    .containsExactly("Amount 100000000 is too large; max is 99999999.99");
            // even when a configured max-amount is higher
            UpiValidator.Limits huge = UpiValidator.Limits.defaults().withMaxAmount(new BigDecimal("1E+12"));
            assertThat(failure(valid().amount(new BigDecimal("1E+10")).limits(huge)).getErrors())
                    .containsExactly("Amount 10000000000 is too large; max is 99999999.99");
        }

        @Test
        @Timeout(5)
        void absurdExponentsAreRejectedQuicklyWithShortMessages() {
            assertThat(failure(valid().amount(new BigDecimal("1E+999999999"))).getErrors())
                    .containsExactly("Amount 1E+999999999 is too large; max is 99999999.99");
            assertThat(failure(valid().amount(new BigDecimal("-1E+999999999"))).getErrors())
                    .containsExactly("Amount must be greater than 0, but was -1E+999999999");
            assertThat(failure(valid().amount(new BigDecimal("1E-999999999"))).getErrors())
                    .containsExactly("Amount 1E-999999999 has 999999999 decimal places; max is 2 (paise)");
            assertThatThrownBy(() -> new UpiPayment("shop@okaxis", "S", new BigDecimal("9E+999999999"),
                    null, null, null)).isInstanceOf(QrIvoException.class);
        }
    }

    @Nested
    class Note {

        @Test
        void acceptsExactly50Chars() {
            assertThat(valid().note("n".repeat(50)).build().note()).hasSize(50);
        }

        @Test
        void rejectsOver50CharsByDefault() {
            assertThat(failure(valid().note("n".repeat(72))).getErrors())
                    .containsExactly("Note is 72 chars; max is 50");
        }

        @Test
        void maxLengthIsConfigurable() {
            UpiValidator.Limits longer = UpiValidator.Limits.defaults().withNoteMaxLength(80);
            UpiValidator.Limits shorter = UpiValidator.Limits.defaults().withNoteMaxLength(10);

            assertThat(valid().note("n".repeat(72)).limits(longer).build()).isNotNull();
            assertThat(failure(valid().note("n".repeat(11)).limits(shorter)).getErrors())
                    .containsExactly("Note is 11 chars; max is 10");
        }

        @Test
        void hindiNoteCountsCharacters() {
            assertThat(valid().note("नमस्ते").build().note()).isEqualTo("नमस्ते");
        }

        @Test
        void blankNoteBecomesNull() {
            assertThat(valid().note("   ").build().note()).isNull();
        }
    }

    @Nested
    class TransactionRef {

        @ParameterizedTest
        @ValueSource(strings = {"ORD123", "ord-2026_07", "A"})
        void acceptsValidRefs(String ref) {
            assertThat(valid().transactionRef(ref).build().transactionRef()).isEqualTo(ref);
        }

        @Test
        void acceptsExactly35Chars() {
            assertThat(valid().transactionRef("R".repeat(35)).build()).isNotNull();
        }

        @Test
        void rejectsOver35Chars() {
            assertThat(failure(valid().transactionRef("R".repeat(36))).getErrors())
                    .containsExactly("Transaction ref is 36 chars; max is 35");
        }

        @ParameterizedTest
        @ValueSource(strings = {"ORD 123", "ORD#1", "ORD/1", "ORD&1", "ऑर्डर"})
        void rejectsBadCharacters(String ref) {
            assertThat(failure(valid().transactionRef(ref)).getErrors())
                    .containsExactly("Transaction ref '" + ref
                            + "' may only contain letters, digits, '-' and '_'");
        }
    }

    @Nested
    class MerchantCode {

        @Test
        void acceptsFourDigits() {
            assertThat(valid().merchantCode("0742").build().merchantCode()).isEqualTo("0742");
        }

        @ParameterizedTest
        @ValueSource(strings = {"123", "12345", "12a4", " 5411", "५४११"})
        void rejectsAnythingElse(String code) {
            assertThat(failure(valid().merchantCode(code)).getErrors())
                    .containsExactly("Merchant code '" + code + "' must be exactly 4 digits, e.g. 5411");
        }
    }

    @Nested
    class MultipleErrors {

        @Test
        void reportsAllErrorsTogether() {
            QrIvoException e = failure(UpiPayment.builder()
                    .payeeVpa("shop@")
                    .payeeName("")
                    .amount(new BigDecimal("10.999"))
                    .note("n".repeat(72))
                    .transactionRef("ORD 1")
                    .merchantCode("12"));

            assertThat(e.getErrors()).containsExactly(
                    "Invalid UPI ID 'shop@': expected format name@bank",
                    "Payee name must not be blank",
                    "Amount 10.999 has 3 decimal places; max is 2 (paise)",
                    "Note is 72 chars; max is 50",
                    "Transaction ref 'ORD 1' may only contain letters, digits, '-' and '_'",
                    "Merchant code '12' must be exactly 4 digits, e.g. 5411");
            assertThat(e.getMessage())
                    .startsWith("Invalid UPI payment (6 problems): ")
                    .contains("Payee name must not be blank; ");
        }

        @Test
        void singleErrorMessageIsJustThatError() {
            assertThat(failure(valid().amount(new BigDecimal("-1"))))
                    .hasMessage("Amount must be greater than 0, but was -1");
        }

        @Test
        void emptyBuilderReportsBothRequiredFields() {
            assertThat(failure(UpiPayment.builder()).getErrors()).containsExactly(
                    "Payee UPI ID must not be blank",
                    "Payee name must not be blank");
        }
    }

    @Nested
    class DirectUse {

        @Test
        void errorsReturnsListWithoutThrowing() {
            UpiPayment ok = valid().build();
            assertThat(UpiValidator.errors(ok, UpiValidator.Limits.defaults())).isEmpty();
            assertThat(UpiValidator.errors(null, UpiValidator.Limits.defaults()))
                    .containsExactly("Payment must not be null");
        }

        @Test
        void validateAppliesStricterLimitsToExistingPayment() {
            UpiPayment p = valid().amount(new BigDecimal("500")).build();
            UpiValidator.Limits limits = UpiValidator.Limits.defaults().withMaxAmount(new BigDecimal("100"));

            assertThatThrownBy(() -> UpiValidator.validate(p, limits))
                    .isInstanceOf(QrIvoException.class)
                    .hasMessage("Amount 500 is more than the maximum allowed 100");
        }

        @Test
        void recordConstructorCannotBypassValidation() {
            assertThatThrownBy(() -> new UpiPayment("bad", "Shop", null, null, null, null))
                    .isInstanceOf(QrIvoException.class)
                    .hasMessage("Invalid UPI ID 'bad': expected format name@bank");
        }

        @Test
        void recordConstructorDoesNotApplyNoteLimit() {
            // Configurable limits are applied by the builder, not the record itself.
            assertThat(new UpiPayment("shop@okaxis", "Shop", null, "n".repeat(72), null, null).note())
                    .hasSize(72);
        }

        @Test
        void singleFieldChecks() {
            assertThat(UpiValidator.payeeVpaErrors("shop@okaxis")).isEmpty();
            assertThat(UpiValidator.payeeVpaErrors("shop@"))
                    .containsExactly("Invalid UPI ID 'shop@': expected format name@bank");
            assertThat(UpiValidator.payeeNameErrors("Shop")).isEmpty();
            assertThat(UpiValidator.payeeNameErrors(null)).containsExactly("Payee name must not be blank");
            assertThat(UpiValidator.merchantCodeErrors(null)).isEmpty();
            assertThat(UpiValidator.merchantCodeErrors("12"))
                    .containsExactly("Merchant code '12' must be exactly 4 digits, e.g. 5411");
        }

        @Test
        void exceptionWithHeading() {
            assertThat(new QrIvoException("Invalid config", List.of("a")))
                    .hasMessage("Invalid config: a");
            assertThat(new QrIvoException("Invalid config", List.of("a", "b")))
                    .hasMessage("Invalid config (2 problems): a; b");
        }

        @Test
        void invalidLimitsAreRejected() {
            assertThatThrownBy(() -> new UpiValidator.Limits(BigDecimal.ZERO, 0))
                    .isInstanceOf(QrIvoException.class)
                    .hasMessageContaining("Max amount must be greater than 0, but was 0")
                    .hasMessageContaining("Note max length must be at least 1, but was 0");
        }
    }
}
