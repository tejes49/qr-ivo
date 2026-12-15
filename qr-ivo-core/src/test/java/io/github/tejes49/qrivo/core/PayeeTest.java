package io.github.tejes49.qrivo.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class PayeeTest {

    private static Payee.Builder valid(String id) {
        return Payee.builder(id).vpa("shop@okaxis").name("Shop");
    }

    private static QrIvoException failure(Payee.Builder builder) {
        return catchThrowableOfType(QrIvoException.class, builder::build);
    }

    @Test
    void builderSetsEveryField() {
        assertThat(valid("p1").merchantCode("5211").mode("05").orgId("159761").merchantId("M1")
                .storeId("S1").terminalId("T1").build())
                .isEqualTo(new Payee("p1", "shop@okaxis", "Shop", "5211", "05", "159761", "M1", "S1", "T1"));
    }

    @Test
    void blankOptionalFieldsBecomeNull() {
        assertThat(valid("p1").merchantCode("").mode(" ").orgId("").merchantId(" ").storeId("")
                .terminalId(" ").build()).isEqualTo(valid("p1").build());
    }

    @ParameterizedTest
    @ValueSource(strings = {"a", "painter-ravi", "seller_42", "a.b", "8b1f0c1e-5a52-4c39-9a53-0d8b2a1f7c11"})
    void acceptsValidIds(String id) {
        assertThat(valid(id).build().id()).isEqualTo(id);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" "})
    void rejectsBlankIds(String id) {
        assertThat(failure(valid(id))).hasMessage("Payee ID must not be blank");
    }

    @ParameterizedTest
    @ValueSource(strings = {"shop@okaxis", "a b", "a/b", "a\n", "ரவி"})
    void rejectsBadIdsIncludingUpiIds(String id) {
        assertThat(failure(valid(id)))
                .hasMessage("Payee ID '" + id + "' must be 1 to 64 letters, digits, '.', '-' or '_'");
    }

    @Test
    void usesTheSameRulesAsAPaymentAndReportsEverythingTogether() {
        assertThat(failure(Payee.builder("p1").vpa("bad").merchantCode("1").mode("1").orgId("1")
                .merchantId("-").storeId("-").terminalId("-")).getErrors()).containsExactly(
                "Invalid UPI ID 'bad': expected format name@bank",
                "Payee name must not be blank",
                "Merchant code '1' must be exactly 4 digits, e.g. 5411",
                "Mode '1' must be exactly 2 digits, e.g. 01",
                "Org ID '1' must be exactly 6 digits, e.g. 123456",
                "Merchant ID '-' may only contain letters and digits",
                "Store ID '-' may only contain letters and digits",
                "Terminal ID '-' may only contain letters and digits");
    }

    @Test
    void lengthLimitsAreCheckedSeparately() {
        Payee longName = valid("p1").name("x".repeat(100)).build();

        assertThat(UpiValidator.payeeErrors(longName, UpiValidator.Limits.defaults()))
                .containsExactly("Payee name is 100 chars; max is 99");
        assertThat(UpiValidator.payeeErrors(longName,
                UpiValidator.Limits.defaults().withPayeeNameMaxLength(100))).isEmpty();
        assertThat(UpiValidator.payeeErrors(null, null)).containsExactly("Payee must not be null");
    }
}
