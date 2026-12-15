package io.github.tejes49.qrivo.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.function.BiFunction;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/** The link params added in 0.2.0: tid, url, mam, mode, purpose, orgid, mid, msid, mtid. */
class UpiMerchantParamsTest {

    private static UpiPayment.Builder base() {
        return UpiPayment.builder().payeeVpa("shop@okaxis").payeeName("Shop").transactionRef("R1");
    }

    /** A payment using every param, each with a different value so a swap can't go unnoticed. */
    static UpiPayment.Builder everyParam() {
        return UpiPayment.builder()
                .terminalId("TERM3").storeId("STORE2").merchantId("MERCH1").orgId("159761")
                .purpose("00").mode("04").minimumAmount(new BigDecimal("100"))
                .referenceUrl("https://shop.example/o?id=1&x=a%20b")
                .transactionId("TID-1").merchantCode("5411").transactionRef("ORD_1")
                .note("Order 1").amount(new BigDecimal("499"))
                .payeeName("Tejes Store").payeeVpa("shop@okaxis");
    }

    private static List<String> errors(UpiPayment.Builder builder) {
        QrIvoException e = catchThrowableOfType(QrIvoException.class, builder::build);
        assertThat(e).as("expected a validation failure").isNotNull();
        return e.getErrors();
    }

    private static List<String> keys(String link) {
        return Arrays.stream(link.substring(UpiLinkBuilder.PREFIX.length()).split("&"))
                .map(pair -> pair.substring(0, pair.indexOf('='))).toList();
    }

    // ---------- Link ----------

    @Test
    void everyParamInFixedOrderAndEncoded() {
        String link = UpiLinkBuilder.build(everyParam().build());

        assertThat(link).isEqualTo("upi://pay?pa=shop@okaxis&pn=Tejes%20Store&mc=5411&tid=TID-1&tr=ORD_1"
                + "&tn=Order%201&am=499.00&mam=100.00&cu=INR"
                + "&url=https%3A%2F%2Fshop.example%2Fo%3Fid%3D1%26x%3Da%2520b"
                + "&mode=04&purpose=00&orgid=159761&mid=MERCH1&msid=STORE2&mtid=TERM3");
        assertThat(keys(link)).containsExactly("pa", "pn", "mc", "tid", "tr", "tn", "am", "mam", "cu",
                "url", "mode", "purpose", "orgid", "mid", "msid", "mtid");
    }

    static Stream<Arguments> singleParams() {
        return Stream.of(
                Arguments.of("tid", base().transactionId("T-1_a"), "&tid=T-1_a&tr=R1&cu=INR"),
                Arguments.of("url", base().referenceUrl("https://a.in/b"),
                        "&tr=R1&cu=INR&url=https%3A%2F%2Fa.in%2Fb"),
                Arguments.of("mam", base().minimumAmount(new BigDecimal("1E+3")), "&tr=R1&mam=1000.00&cu=INR"),
                Arguments.of("mode", base().mode("01"), "&tr=R1&cu=INR&mode=01"),
                Arguments.of("purpose", base().purpose("12"), "&tr=R1&cu=INR&purpose=12"),
                Arguments.of("orgid", base().orgId("000001"), "&tr=R1&cu=INR&orgid=000001"),
                Arguments.of("mid", base().merchantId("M1"), "&tr=R1&cu=INR&mid=M1"),
                Arguments.of("msid", base().storeId("S1"), "&tr=R1&cu=INR&msid=S1"),
                Arguments.of("mtid", base().terminalId("T1"), "&tr=R1&cu=INR&mtid=T1"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("singleParams")
    void eachParamAloneGoesInItsPlace(String key, UpiPayment.Builder builder, String expectedTail) {
        assertThat(UpiLinkBuilder.build(builder.build()))
                .isEqualTo("upi://pay?pa=shop@okaxis&pn=Shop" + expectedTail);
    }

    @Test
    void blankParamsBecomeNullAndAreSkipped() {
        UpiPayment p = UpiPayment.builder().payeeVpa("shop@okaxis").payeeName("Shop")
                .transactionId(" ").referenceUrl("").mode(" ").purpose("").orgId(" ")
                .merchantId("").storeId(" ").terminalId("").build();

        assertThat(p).isEqualTo(new UpiPayment("shop@okaxis", "Shop", null, null, null, null));
        assertThat(UpiLinkBuilder.build(p)).isEqualTo("upi://pay?pa=shop@okaxis&pn=Shop&cu=INR");
    }

    // ---------- Formats ----------

    @ParameterizedTest
    @ValueSource(strings = {"T 1", "T#1", "T/1", "ऑर्डर"})
    void transactionIdRejectsBadCharacters(String tid) {
        assertThat(errors(base().transactionId(tid))).containsExactly(
                "Transaction ID '" + tid + "' may only contain letters, digits, '-' and '_'");
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://shop.example", "HTTPS://shop.example/a?b=c#d",
            "https://shop.example:8443/x", "https://दुकान.example/a"})
    void referenceUrlAcceptsHttps(String url) {
        assertThat(base().referenceUrl(url).build().referenceUrl()).isEqualTo(url);
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://shop.example", "shop.example", "https://", "https:shop.example",
            "https:///path", "https://shop example", "javascript:alert(1)", "ftp://shop.example",
            " https://shop.example", "https://shop.example/\n"})
    void referenceUrlRejectsAnythingElse(String url) {
        assertThat(errors(base().referenceUrl(url))).containsExactly("Invalid reference URL '" + url
                + "': expected a full https:// URL, e.g. https://shop.example/orders/123");
    }

    @ParameterizedTest
    @ValueSource(strings = {"1", "001", "0a", " 1", "१२"})
    void modeAndPurposeMustBeTwoDigits(String value) {
        assertThat(errors(base().mode(value)))
                .containsExactly("Mode '" + value + "' must be exactly 2 digits, e.g. 01");
        assertThat(errors(base().purpose(value)))
                .containsExactly("Purpose '" + value + "' must be exactly 2 digits, e.g. 00");
    }

    @ParameterizedTest
    @ValueSource(strings = {"12345", "1234567", "12345a", "12 456"})
    void orgIdMustBeSixDigits(String value) {
        assertThat(errors(base().orgId(value)))
                .containsExactly("Org ID '" + value + "' must be exactly 6 digits, e.g. 123456");
    }

    @ParameterizedTest
    @ValueSource(strings = {"M-1", "M_1", "M 1", "M&1"})
    void merchantStoreAndTerminalIdsAreLettersAndDigits(String id) {
        String rest = " '" + id + "' may only contain letters and digits";
        assertThat(errors(base().merchantId(id).storeId(id).terminalId(id)))
                .containsExactly("Merchant ID" + rest, "Store ID" + rest, "Terminal ID" + rest);
    }

    // ---------- Minimum amount ----------

    @ParameterizedTest
    @CsvSource({
            "0,         'Minimum amount must be greater than 0, but was 0'",
            "-1,        'Minimum amount must be greater than 0, but was -1'",
            "1.234,     'Minimum amount 1.234 has 3 decimal places; max is 2 (paise)'",
            "100000000, 'Minimum amount 100000000 is too large; max is 99999999.99'"
    })
    void minimumAmountFollowsTheAmountRules(String minimum, String message) {
        assertThat(errors(base().minimumAmount(new BigDecimal(minimum)))).containsExactly(message);
    }

    @Test
    void minimumAmountRespectsMaxAmount() {
        UpiValidator.Limits limits = UpiValidator.Limits.defaults().withMaxAmount(BigDecimal.TEN);

        assertThat(errors(base().minimumAmount(new BigDecimal("11")).limits(limits)))
                .containsExactly("Minimum amount 11 is more than the maximum allowed 10");
    }

    @Test
    void minimumAmountMustNotExceedAmount() {
        assertThat(errors(base().amount(new BigDecimal("10")).minimumAmount(new BigDecimal("10.01"))))
                .containsExactly("Minimum amount 10.01 must not be more than the amount 10");
        assertThat(base().amount(new BigDecimal("10")).minimumAmount(new BigDecimal("10.00")).build())
                .isNotNull();
    }

    @Test
    @Timeout(5)
    void absurdMinimumAmountIsRejectedQuickly() {
        assertThat(errors(base().amount(BigDecimal.ONE).minimumAmount(new BigDecimal("1E+999999999"))))
                .containsExactly("Minimum amount 1E+999999999 is too large; max is 99999999.99");
    }

    // ---------- Transaction ref is required for merchant links ----------

    static Stream<Arguments> paramsNeedingRef() {
        return Stream.of(
                Arguments.of("mode", base().mode("01")),
                Arguments.of("org ID", base().orgId("123456")),
                Arguments.of("merchant ID", base().merchantId("M1")),
                Arguments.of("store ID", base().storeId("S1")),
                Arguments.of("terminal ID", base().terminalId("T1")));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("paramsNeedingRef")
    void merchantParamsNeedATransactionRef(String name, UpiPayment.Builder builder) {
        String message = "Transaction ref is required when these are set: " + name;

        assertThat(errors(builder.transactionRef(null))).containsExactly(message);
        assertThat(errors(builder.transactionRef("  "))).containsExactly(message);
    }

    @Test
    void otherNewParamsDoNotNeedATransactionRef() {
        assertThat(base().transactionRef(null).transactionId("T1").referenceUrl("https://a.in")
                .minimumAmount(BigDecimal.ONE).purpose("00").build()).isNotNull();
    }

    // ---------- The record itself ----------

    @Test
    void recordConstructorCannotBypassTheNewRules() {
        QrIvoException e = catchThrowableOfType(QrIvoException.class, () -> new UpiPayment(
                "shop@okaxis", "Shop", BigDecimal.ONE, null, null, null,
                "T 1", "http://a", BigDecimal.TEN, "1", "2", "3", "M-", "S-", "T-"));

        assertThat(e.getErrors()).hasSize(10); // 9 bad values + the missing transaction ref
    }

    @Test
    void sixArgumentConstructorStillBehavesLikeVersion010() {
        assertThat(new UpiPayment("shop@okaxis", "Shop", BigDecimal.ONE, "N", "R1", "5411"))
                .isEqualTo(UpiPayment.builder().payeeVpa("shop@okaxis").payeeName("Shop")
                        .amount(BigDecimal.ONE).note("N").transactionRef("R1").merchantCode("5411").build());
        assertThat(catchThrowableOfType(QrIvoException.class, () -> new UpiPayment(
                "shop@okaxis", "x".repeat(100), null, null, "R".repeat(36), null)).getErrors())
                .containsExactly("Payee name is 100 chars; max is 99", "Transaction ref is 36 chars; max is 35");
    }

    // ---------- Single-field checks ----------

    static Stream<Arguments> limitedFieldChecks() {
        BiFunction<String, UpiValidator.Limits, List<String>> tid = UpiValidator::transactionIdErrors;
        BiFunction<String, UpiValidator.Limits, List<String>> url = UpiValidator::referenceUrlErrors;
        BiFunction<String, UpiValidator.Limits, List<String>> mid = UpiValidator::merchantIdErrors;
        BiFunction<String, UpiValidator.Limits, List<String>> msid = UpiValidator::storeIdErrors;
        BiFunction<String, UpiValidator.Limits, List<String>> mtid = UpiValidator::terminalIdErrors;
        return Stream.of(
                Arguments.of("Transaction ID", tid, "T1", "T".repeat(36)),
                Arguments.of("Reference URL", url, "https://a.in", "https://a.in/" + "x".repeat(244)),
                Arguments.of("Merchant ID", mid, "M1", "M".repeat(21)),
                Arguments.of("Store ID", msid, "S1", "S".repeat(21)),
                Arguments.of("Terminal ID", mtid, "T1", "T".repeat(21)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("limitedFieldChecks")
    void singleFieldChecksWithLimits(String label,
            BiFunction<String, UpiValidator.Limits, List<String>> check, String good, String tooLong) {
        assertThat(check.apply(null, null)).isEmpty();
        assertThat(check.apply(good, null)).isEmpty();
        assertThat(check.apply(tooLong, null)).singleElement().asString().startsWith(label + " is ");
    }

    @Test
    void singleFieldChecksWithFixedFormats() {
        assertThat(UpiValidator.modeErrors("01")).isEmpty();
        assertThat(UpiValidator.modeErrors("1")).hasSize(1);
        assertThat(UpiValidator.purposeErrors(null)).isEmpty();
        assertThat(UpiValidator.purposeErrors("1")).hasSize(1);
        assertThat(UpiValidator.orgIdErrors("123456")).isEmpty();
        assertThat(UpiValidator.orgIdErrors("1")).hasSize(1);
        assertThat(UpiValidator.minimumAmountErrors(null, null)).isEmpty();
        assertThat(UpiValidator.minimumAmountErrors(BigDecimal.ZERO, null)).hasSize(1);
    }
}
