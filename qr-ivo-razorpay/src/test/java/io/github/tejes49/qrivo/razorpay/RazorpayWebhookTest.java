package io.github.tejes49.qrivo.razorpay;

import com.google.gson.JsonParser;
import io.github.tejes49.qrivo.payments.InMemoryPaymentStore;
import io.github.tejes49.qrivo.payments.PaymentConfirmation;
import io.github.tejes49.qrivo.payments.PaymentRequest;
import io.github.tejes49.qrivo.payments.PaymentService;
import io.github.tejes49.qrivo.payments.PaymentSource;
import io.github.tejes49.qrivo.payments.PaymentStatus;
import io.github.tejes49.qrivo.razorpay.RazorpayWebhookHandler.Result;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;

import static io.github.tejes49.qrivo.razorpay.Samples.WEBHOOK_SECRET;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Payload: the qr_code.credited sample from https://razorpay.com/docs/webhooks/qr-codes */
class RazorpayWebhookTest {

    private static final String SAMPLE = Samples.doc("qr-code-credited.json");

    /**
     * Calculated outside this project with Python, following
     * https://razorpay.com/docs/webhooks/validate-test:
     * {@code hmac.new(b'fake-webhook-secret', body, hashlib.sha256).hexdigest()}.
     */
    private static final String SAMPLE_SIGNATURE = "45ab84e1be8c080b5b0704a8d7a1e8402417ec4524cd7d8a333fb9f0bf790f0d";

    private final RazorpayWebhookVerifier verifier = new RazorpayWebhookVerifier(WEBHOOK_SECRET);
    private final InMemoryPaymentStore store = new InMemoryPaymentStore();
    private final PaymentService payments = Samples.payments(store, new Samples.FakeClock()).build();
    private final RazorpayWebhookHandler handler = new RazorpayWebhookHandler(verifier, store, payments);

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private Result deliver(String body) {
        return handler.handle(bytes(body), Samples.sign(body, WEBHOOK_SECRET));
    }

    private PaymentRequest create(String amount) {
        return payments.create("ORD1", new BigDecimal(amount), "shop").request();
    }

    private PaymentRequest stored(PaymentRequest p) {
        return store.findById(p.id()).orElseThrow();
    }

    // ---- signature ----

    @Test
    void acceptsASignatureCalculatedElsewhere() {
        assertThat(verifier.isValid(bytes(SAMPLE), SAMPLE_SIGNATURE)).isTrue();
    }

    @Test
    void oneChangedByteAnywhereIsRejected() {
        byte[] body = bytes(SAMPLE);
        for (int i = 0; i < body.length; i++) {
            body[i] ^= 1;
            assertThat(verifier.isValid(body, SAMPLE_SIGNATURE)).as("byte %d", i).isFalse();
            body[i] ^= 1;
        }
        assertThat(verifier.isValid(body, SAMPLE_SIGNATURE)).isTrue();
    }

    @Test
    void sameJsonWrittenAgainIsRejectedBecauseRawBytesCount() {
        String rewritten = JsonParser.parseString(SAMPLE).toString();
        assertThat(JsonParser.parseString(rewritten)).isEqualTo(JsonParser.parseString(SAMPLE));
        assertThat(verifier.isValid(bytes(rewritten), SAMPLE_SIGNATURE)).isFalse();
        assertThat(verifier.isValid(bytes(SAMPLE + "\n"), SAMPLE_SIGNATURE)).isFalse();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " ", "45ab84e1", "not-hex-at-all"})
    void missingOrBrokenSignatureIsRejected(String signature) {
        assertThat(verifier.isValid(bytes(SAMPLE), signature)).isFalse();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "   "})
    void withoutAWebhookSecretEverythingIsRejected(String secret) {
        RazorpayWebhookVerifier none = new RazorpayWebhookVerifier(secret);
        assertThat(none.isValid(bytes(SAMPLE), SAMPLE_SIGNATURE)).isFalse();
        assertThat(none.isValid(bytes(SAMPLE), "")).isFalse();
    }

    @Test
    void theApiKeySecretIsNotTheWebhookSecret() {
        assertThat(verifier.isValid(bytes(SAMPLE), Samples.sign(SAMPLE, Samples.KEY_SECRET))).isFalse();
    }

    // ---- handling ----

    @Test
    void creditedPaymentMarksTheRequestAsPaidOnceHoweverOftenItIsSent() {
        PaymentRequest p = create("499");
        String body = Samples.credited(p.reference(), 49900, "pay_Test1");
        assertThat(deliver(body)).isEqualTo(Result.RECORDED);
        PaymentRequest paid = stored(p);
        assertThat(paid.status()).isEqualTo(PaymentStatus.PAID);
        assertThat(paid.confirmation())
                .isEqualTo(new PaymentConfirmation(PaymentSource.GATEWAY_WEBHOOK, "pay_Test1", null));
        assertThat(deliver(body)).isEqualTo(Result.RECORDED);
        assertThat(stored(p)).isEqualTo(paid);
    }

    @ParameterizedTest
    @CsvSource({"1.00,100", "499,49900", "10.50,1050", "99999999.99,9999999999"})
    void amountsMatchToThePaisa(String rupees, long paise) {
        PaymentRequest exact = create(rupees);
        deliver(Samples.credited(exact.reference(), paise, "pay_Test1"));
        assertThat(stored(exact).status()).isEqualTo(PaymentStatus.PAID);

        PaymentRequest less = payments.create("ORD2", new BigDecimal(rupees), "shop").request();
        deliver(Samples.credited(less.reference(), paise - 1, "pay_Test2"));
        assertThat(stored(less).status()).isEqualTo(PaymentStatus.NEEDS_REVIEW);
    }

    @Test
    void wrongSignatureChangesNothing() {
        PaymentRequest p = create("499");
        String body = Samples.credited(p.reference(), 49900, "pay_Test1");
        assertThat(handler.handle(bytes(body), Samples.sign(body, "other-secret"))).isEqualTo(Result.REJECTED);
        assertThat(handler.handle(bytes(body), null)).isEqualTo(Result.REJECTED);
        // Rejected before parsing: even a body that is not JSON gives no other answer.
        assertThat(handler.handle(bytes("{not json"), "00")).isEqualTo(Result.REJECTED);
        assertThat(stored(p)).isEqualTo(p);
    }

    @Test
    void theUnchangedDocSampleIsNotOursAndIsIgnored() {
        assertThat(handler.handle(bytes(SAMPLE), SAMPLE_SIGNATURE)).isEqualTo(Result.IGNORED);
        // Razorpay writes empty notes as a list.
        assertThat(deliver(SAMPLE.replaceAll("\"notes\": \\{[^}]*}", "\"notes\": []"))).isEqualTo(Result.IGNORED);
    }

    @Test
    void otherEventsAndUnknownReferencesAreIgnored() {
        PaymentRequest p = create("499");
        String body = Samples.credited(p.reference(), 49900, "pay_Test1");
        assertThat(deliver(body.replace("qr_code.credited", "qr_code.closed"))).isEqualTo(Result.IGNORED);
        assertThat(deliver("{\"event\":\"payment.captured\"}")).isEqualTo(Result.IGNORED);
        assertThat(deliver("{}")).isEqualTo(Result.IGNORED);
        assertThat(deliver(Samples.credited("UNKNOWN", 49900, "pay_Test1"))).isEqualTo(Result.IGNORED);
        assertThat(stored(p)).isEqualTo(p);
    }

    @Test
    void moneyThatDidNotStayIsNotAPayment() {
        PaymentRequest p = create("499");
        String body = Samples.credited(p.reference(), 49900, "pay_Test1");
        for (String status : new String[] {"created", "authorized", "refunded", "failed"}) {
            assertThat(deliver(body.replace("\"status\": \"captured\"", "\"status\": \"" + status + "\"")))
                    .isEqualTo(Result.IGNORED);
        }
        assertThat(deliver(body.replace("\"INR\"", "\"USD\""))).isEqualTo(Result.IGNORED);
        assertThat(stored(p)).isEqualTo(p);
    }

    @Test
    void signedButUnreadableWebhooksFailSoRazorpaySendsThemAgain() {
        PaymentRequest p = create("499");
        String body = Samples.credited(p.reference(), 49900, "pay_Test1");
        assertThatThrownBy(() -> deliver("[1]")).isInstanceOf(RazorpayException.class);
        assertThatThrownBy(() -> deliver("{not json")).isInstanceOf(RazorpayException.class);
        assertThatThrownBy(() -> deliver(body.replace("\"amount\": 49900,", "\"amount\": 499.5,")))
                .isInstanceOf(RazorpayException.class).hasMessageContaining("whole number");
        assertThatThrownBy(() -> deliver(body.replace("\"amount\": 49900,", "")))
                .isInstanceOf(RazorpayException.class).hasMessageContaining("without an id or amount");
        assertThat(stored(p)).isEqualTo(p);
    }
}
