package io.github.tejes49.qrivo.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class UpiLinkBuilderTest {

    private static UpiPayment.Builder base() {
        return UpiPayment.builder().payeeVpa("shop@okaxis").payeeName("Tejes Store");
    }

    private static String link(UpiPayment.Builder builder) {
        return UpiLinkBuilder.build(builder.build());
    }

    /** Splits the query into raw (still encoded) key → value, keeping order. */
    private static Map<String, String> rawParams(String link) {
        Map<String, String> params = new LinkedHashMap<>();
        for (String pair : link.substring(UpiLinkBuilder.PREFIX.length()).split("&")) {
            int eq = pair.indexOf('=');
            params.put(pair.substring(0, eq), pair.substring(eq + 1));
        }
        return params;
    }

    private static String decoded(String link, String key) {
        return URLDecoder.decode(rawParams(link).get(key), StandardCharsets.UTF_8);
    }

    // ---- Full links ----

    @Test
    void buildsTheExampleFromTheReadme() {
        String link = link(base()
                .amount(new BigDecimal("499"))
                .note("Order 123")
                .transactionRef("ORD123"));

        assertThat(link).isEqualTo(
                "upi://pay?pa=shop@okaxis&pn=Tejes%20Store&tr=ORD123&tn=Order%20123&am=499.00&cu=INR");
    }

    @Test
    void minimalLinkHasOnlyPayeeAndCurrency() {
        assertThat(link(base())).isEqualTo("upi://pay?pa=shop@okaxis&pn=Tejes%20Store&cu=INR");
    }

    @Test
    void allFieldsInFixedOrder() {
        String link = link(base()
                .merchantCode("5411")
                .transactionRef("ORD-9")
                .note("Thanks")
                .amount(new BigDecimal("1.5")));

        assertThat(link).isEqualTo(
                "upi://pay?pa=shop@okaxis&pn=Tejes%20Store&mc=5411&tr=ORD-9&tn=Thanks&am=1.50&cu=INR");
    }

    // ---- Param order ----

    @Test
    void paramOrderIsAlwaysTheSameRegardlessOfBuilderCallOrder() {
        UpiPayment a = UpiPayment.builder()
                .payeeVpa("shop@okaxis").payeeName("Shop").merchantCode("5411")
                .transactionRef("R1").note("N").amount(BigDecimal.TEN).build();
        UpiPayment b = UpiPayment.builder()
                .amount(BigDecimal.TEN).note("N").transactionRef("R1")
                .merchantCode("5411").payeeName("Shop").payeeVpa("shop@okaxis").build();

        assertThat(UpiLinkBuilder.build(a)).isEqualTo(UpiLinkBuilder.build(b));
        assertThat(rawParams(UpiLinkBuilder.build(a)).keySet())
                .containsExactly("pa", "pn", "mc", "tr", "tn", "am", "cu");
    }

    @Test
    void skippedParamsKeepRelativeOrder() {
        String link = link(base().note("N").merchantCode("5411"));

        assertThat(rawParams(link).keySet()).containsExactly("pa", "pn", "mc", "tn", "cu");
    }

    // ---- Shape ----

    @Test
    void alwaysStartsWithPrefixAndHasNoTrailingOrDoubleAmpersand() {
        List<String> links = new ArrayList<>();
        links.add(link(base()));
        links.add(link(base().amount(BigDecimal.ONE)));
        links.add(link(base().note("n").transactionRef("r").merchantCode("1234").amount(BigDecimal.ONE)));
        links.add(link(base().note("ends with &")));

        assertThat(links).allSatisfy(l -> {
            assertThat(l).startsWith("upi://pay?pa=");
            assertThat(l).doesNotEndWith("&");
            assertThat(l).doesNotContain("&&");
            assertThat(l).doesNotContain("?&");
            assertThat(l).endsWith("&cu=INR");
        });
    }

    @Test
    void currencyIsAlwaysInr() {
        assertThat(rawParams(link(base())).get("cu")).isEqualTo("INR");
    }

    // ---- Encoding ----

    @Test
    void spacesBecomePercent20NotPlus() {
        String link = link(base().note("Order for table 4"));

        assertThat(rawParams(link).get("tn")).isEqualTo("Order%20for%20table%204");
        assertThat(link).doesNotContain("+");
    }

    @Test
    void ampersandHashAndEqualsInNoteAreEncoded() {
        String link = link(base().note("A&B #1 x=y"));

        assertThat(rawParams(link).get("tn")).isEqualTo("A%26B%20%231%20x%3Dy");
        assertThat(decoded(link, "tn")).isEqualTo("A&B #1 x=y");
    }

    @Test
    void allSpecialCharactersInNoteAreFullyEncoded() {
        String link = link(base().note("a&b#c=d%e+f?g"));

        assertThat(rawParams(link).get("tn")).isEqualTo("a%26b%23c%3Dd%25e%2Bf%3Fg");
        assertThat(decoded(link, "tn")).isEqualTo("a&b#c=d%e+f?g");
        // A literal '+' must become %2B, never a space
        assertThat(rawParams(link).get("tn")).doesNotContain("+").doesNotContain("%20");
    }

    @Test
    void atSignInUpiIdIsNotEncoded() {
        String link = link(UpiPayment.builder().payeeVpa("my.shop-1_x@okhdfcbank").payeeName("S"));

        assertThat(link).startsWith("upi://pay?pa=my.shop-1_x@okhdfcbank&");
        assertThat(link).doesNotContain("%40");
    }

    @Test
    void atSignElsewhereIsEncoded() {
        String link = link(base().note("pay @ counter"));

        assertThat(rawParams(link).get("tn")).isEqualTo("pay%20%40%20counter");
    }

    @Test
    void tamilPayeeNameIsUtf8Encoded() {
        String link = link(UpiPayment.builder().payeeVpa("shop@okaxis").payeeName("தேஜஸ் கடை"));

        assertThat(rawParams(link).get("pn")).isEqualTo(
                "%E0%AE%A4%E0%AF%87%E0%AE%9C%E0%AE%B8%E0%AF%8D%20%E0%AE%95%E0%AE%9F%E0%AF%88");
        assertThat(decoded(link, "pn")).isEqualTo("தேஜஸ் கடை");
    }

    @Test
    void hindiNoteIsUtf8Encoded() {
        String link = link(base().note("नमस्ते दुकान"));

        assertThat(rawParams(link).get("tn")).isEqualTo(
                "%E0%A4%A8%E0%A4%AE%E0%A4%B8%E0%A5%8D%E0%A4%A4%E0%A5%87%20"
                        + "%E0%A4%A6%E0%A5%81%E0%A4%95%E0%A4%BE%E0%A4%A8");
        assertThat(decoded(link, "tn")).isEqualTo("नमस्ते दुकान");
    }

    @Test
    void linkIsPureAscii() {
        String link = link(UpiPayment.builder().payeeVpa("shop@okaxis").payeeName("தேஜஸ் கடை")
                .note("नमस्ते ₹ 🙏"));

        assertThat(link.chars().allMatch(c -> c < 128)).isTrue();
    }

    // ---- Amount ----

    @ParameterizedTest(name = "{0} -> am={1}")
    @CsvSource({
            "499,       499.00",
            "1000,      1000.00",
            "1E+3,      1000.00",
            "10.500,    10.50",
            "10.5,      10.50",
            "0.01,      0.01",
            "499.00,    499.00",
            "1,         1.00",
            "123456.78, 123456.78",
            "1E+7,      10000000.00"
    })
    void amountAlwaysHasTwoDecimalsAndNoExponent(String input, String expected) {
        String link = link(base().amount(new BigDecimal(input)));

        assertThat(rawParams(link).get("am")).isEqualTo(expected);
        assertThat(link).doesNotContain("E+").doesNotContain("E-");
    }

    @Test
    void thousandIsNeverPrintedInScientificNotation() {
        BigDecimal scientific = new BigDecimal("1E+3");
        assertThat(scientific.toString()).isEqualTo("1E+3"); // the trap we are avoiding

        assertThat(link(base().amount(scientific))).contains("&am=1000.00&");
    }

    @Test
    void noAmountMeansNoAmParam() {
        String link = link(base().note("Donation").amount(null));

        assertThat(link).doesNotContain("am=");
        assertThat(rawParams(link)).doesNotContainKey("am");
    }

    // ---- Misc ----

    @Test
    void decodingEveryParamGivesBackTheOriginalValues() {
        UpiPayment p = UpiPayment.builder()
                .payeeVpa("shop@okaxis").payeeName("Raja & Sons, ಬೆಂಗಳೂರು")
                .merchantCode("5411").transactionRef("INV_2026-001")
                .note("50% off? yes! #deal").amount(new BigDecimal("2500.5")).build();
        String link = UpiLinkBuilder.build(p);

        assertThat(decoded(link, "pa")).isEqualTo(p.payeeVpa());
        assertThat(decoded(link, "pn")).isEqualTo(p.payeeName());
        assertThat(decoded(link, "mc")).isEqualTo(p.merchantCode());
        assertThat(decoded(link, "tr")).isEqualTo(p.transactionRef());
        assertThat(decoded(link, "tn")).isEqualTo(p.note());
        assertThat(decoded(link, "am")).isEqualTo("2500.50");
    }

    @Test
    void nullPaymentIsRejected() {
        assertThatThrownBy(() -> UpiLinkBuilder.build(null))
                .isInstanceOf(QrIvoException.class)
                .hasMessage("Payment must not be null");
    }
}
