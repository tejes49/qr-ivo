package io.github.tejes49.qrivo.razorpay;

import com.github.tomakehurst.wiremock.client.MappingBuilder;
import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.junit5.WireMockRuntimeInfo;
import com.github.tomakehurst.wiremock.junit5.WireMockTest;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.client.j2se.BufferedImageLuminanceSource;
import com.google.zxing.common.HybridBinarizer;
import io.github.tejes49.qrivo.core.QrIvoException;
import io.github.tejes49.qrivo.core.QrOptions;
import io.github.tejes49.qrivo.payments.GatewayQr;
import io.github.tejes49.qrivo.payments.InMemoryPaymentStore;
import io.github.tejes49.qrivo.payments.PaymentRequest;
import io.github.tejes49.qrivo.payments.PaymentService;
import io.github.tejes49.qrivo.payments.PaymentSource;
import io.github.tejes49.qrivo.payments.PaymentStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import javax.imageio.ImageIO;
import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.verify;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** All HTTP goes to WireMock on localhost. Responses are Razorpay's own doc samples where possible. */
@WireMockTest
class RazorpayGatewayTest {

    private static final String QR_CODES = "/v1/payments/qr_codes";
    private static final String QR = "qr_HMsVL8HOpbMcjU";
    private static final String CLOSE = QR_CODES + "/" + QR + "/close";
    private static final String PAYMENTS = QR_CODES + "/" + QR + "/payments";
    private static final String ERROR = """
            {"error": {"code": "BAD_REQUEST_ERROR", "description": "The api key provided is invalid"}}""";

    private final Samples.FakeClock clock = new Samples.FakeClock();
    private final InMemoryPaymentStore store = new InMemoryPaymentStore();
    private final PaymentService payments = Samples.payments(store, clock).expiry(Duration.ofMinutes(35)).build();
    private RazorpayClient client;
    private RazorpayGateway gateway;

    @BeforeEach
    void setUp(WireMockRuntimeInfo wireMock) {
        client = client(wireMock.getHttpBaseUrl()).build();
        gateway = gateway(RazorpayGateway.DEFAULT_CLOSE_BY);
        stubFor(post(CLOSE).willReturn(okJson(Samples.doc("close-qr-response.json"))));
    }

    private static RazorpayClient.Builder client(String url) {
        return RazorpayClient.builder(Samples.KEY_ID, Samples.KEY_SECRET).baseUrl(url)
                .readTimeout(Duration.ofSeconds(5)).retryDelay(Duration.ofMillis(1));
    }

    private RazorpayGateway gateway(Duration closeBy) {
        return new RazorpayGateway(client, payments, closeBy, clock);
    }

    private PaymentRequest create(String amount) {
        return payments.create("ORD1", new BigDecimal(amount), "shop").request();
    }

    private PaymentRequest stored(PaymentRequest p) {
        return store.findById(p.id()).orElseThrow();
    }

    /** The doc sample of a new QR code, with this amount and closing time. */
    private static String qrResponse(long paise, Instant closeBy, String extra) {
        return Samples.doc("create-qr-response.json")
                .replace("\"payment_amount\": 300", "\"payment_amount\": " + paise)
                .replace("\"close_by\": 1681615838", extra + "\"close_by\": " + closeBy.getEpochSecond());
    }

    private void stubCreate(long paise) {
        stubCreate(paise, "");
    }

    private void stubCreate(long paise, String extra) {
        stubFor(post(QR_CODES).willReturn(okJson(qrResponse(paise, clock.instant().plus(Duration.ofMinutes(30)), extra))));
    }

    // ---- the whole flow ----

    @Test
    void createThenWebhookThenPaid() {
        PaymentRequest p = create("499");
        stubCreate(49900);
        PaymentRequest withQr = gateway.createQr(p);
        assertThat(withQr.gatewayQr()).isEqualTo(new GatewayQr(QR, null, "https://rzp.io/i/BWcUVrLp",
                clock.instant().plus(Duration.ofMinutes(30))));
        assertThat(stored(p)).isEqualTo(withQr);

        clock.advance(Duration.ofMinutes(30).plusSeconds(20));      // paid at the last moment, reported later
        String body = Samples.credited(p.reference(), 49900, "pay_Test1");
        RazorpayWebhookHandler webhook = new RazorpayWebhookHandler(
                new RazorpayWebhookVerifier(Samples.WEBHOOK_SECRET), store, payments);
        assertThat(webhook.handle(body.getBytes(StandardCharsets.UTF_8), Samples.sign(body, Samples.WEBHOOK_SECRET)))
                .isEqualTo(RazorpayWebhookHandler.Result.RECORDED);
        assertThat(stored(p).status()).isEqualTo(PaymentStatus.PAID);
        assertThat(stored(p).gatewayQr()).isEqualTo(withQr.gatewayQr());
    }

    // ---- create ----

    @ParameterizedTest
    @CsvSource({"1.00,100", "499,49900", "10.50,1050", "99999999.99,9999999999"})
    void sendsExactlyWhatRazorpayDocuments(String rupees, long paise) {
        PaymentRequest p = create(rupees);
        stubCreate(paise);
        gateway.createQr(p);
        // Razorpay refuses unknown fields, so nothing extra may be sent.
        verify(1, postRequestedFor(urlEqualTo(QR_CODES))
                .withHeader("Content-Type", equalTo("application/json"))
                .withHeader("Authorization", equalTo("Basic cnpwX3Rlc3RfRmFrZUtleUZvclRlc3RzOmZha2Uta2V5LXNlY3JldA=="))
                .withRequestBody(equalToJson("""
                        {"type": "upi_qr", "usage": "single_use", "fixed_amount": true, "payment_amount": %d,
                         "description": "Order ORD1", "close_by": %d,
                         "notes": {"qr_ivo_reference": "%s", "order_id": "ORD1"}}"""
                        .formatted(paise, clock.instant().plus(Duration.ofMinutes(30)).getEpochSecond(), p.reference()))));
    }

    @Test
    void callingItAgainReturnsTheSameQrWithoutAskingRazorpay() {
        PaymentRequest p = create("499");
        stubCreate(49900);
        PaymentRequest withQr = gateway.createQr(p);
        assertThat(gateway.createQr(withQr)).isEqualTo(withQr);
        verify(1, postRequestedFor(urlEqualTo(QR_CODES)));
    }

    @Test
    void theSlowerOfTwoQrCodesIsClosedAgain() {
        PaymentRequest p = create("499");
        stubCreate(49900);
        GatewayQr other = new GatewayQr("qr_other", null, "https://rzp.io/i/other", p.expiresAt());
        payments.attachGatewayQr(p.id(), other);
        assertThat(gateway.createQr(p).gatewayQr()).isEqualTo(other);       // p is the state from before
        verify(1, postRequestedFor(urlEqualTo(CLOSE)));
    }

    @Test
    void aQrForARequestCancelledMeanwhileIsClosedAgain() {
        PaymentRequest p = create("499");
        stubCreate(49900);
        payments.cancel(p.id());
        assertThatThrownBy(() -> gateway.createQr(p)).isInstanceOf(QrIvoException.class)
                .hasMessageContaining("CANCELLED");
        verify(1, postRequestedFor(urlEqualTo(CLOSE)));
    }

    @Test
    void closesWhenTheRequestExpiresIfThatIsSooner() {
        PaymentRequest p = create("499");
        clock.advance(Duration.ofMinutes(20));
        stubCreate(49900);
        gateway.createQr(p);
        verify(postRequestedFor(urlEqualTo(QR_CODES)).withRequestBody(equalToJson(
                "{\"close_by\": " + p.expiresAt().getEpochSecond() + "}", true, true)));
    }

    @Test
    void usesTheClosingTimeThatRazorpayApplied() {
        PaymentRequest p = create("499");
        Instant applied = clock.instant().plus(Duration.ofMinutes(12));
        stubFor(post(QR_CODES).willReturn(okJson(qrResponse(49900, applied, ""))));
        assertThat(gateway.createQr(p).gatewayQr().closesAt()).isEqualTo(applied);
    }

    @Test
    void refusesWithoutCallingRazorpayIfTheRequestIsDoneOrAboutToExpire() {
        PaymentRequest p = create("499");
        clock.advance(Duration.ofMinutes(33));                      // 2 minutes left
        assertThatThrownBy(() -> gateway.createQr(p)).isInstanceOf(QrIvoException.class)
                .hasMessageContaining("expires too soon");
        clock.advance(Duration.ofHours(1));                         // close_by would be in the past
        assertThatThrownBy(() -> gateway.createQr(p)).isInstanceOf(QrIvoException.class);
        assertThatThrownBy(() -> gateway.createQr(payments.cancel(p.id()))).isInstanceOf(QrIvoException.class);
        verify(0, postRequestedFor(anyUrl()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"PT-1M", "PT0S", "PT2M", "PT2H0.001S", "P1D"})
    void closeByOutOfRangeFailsAtStartup(Duration closeBy) {
        assertThatThrownBy(() -> gateway(closeBy)).isInstanceOf(QrIvoException.class)
                .hasMessageContaining("3 minutes to 2 hours");
    }

    @Test
    void closeByMayBeTwoHoursAndIsThirtyMinutesByDefault() {
        assertThat(RazorpayGateway.DEFAULT_CLOSE_BY).isEqualTo(Duration.ofMinutes(30));
        assertThat(gateway(Duration.ofHours(2))).isNotNull();
        assertThat(gateway(Duration.ofMinutes(3))).isNotNull();
    }

    @Test
    void answersThatCantBeTrustedAreRefused() {
        PaymentRequest p = create("499");
        Instant close = clock.instant().plus(Duration.ofMinutes(30));
        String good = qrResponse(49900, close, "");
        for (String bad : List.of(qrResponse(499, close, ""), good.replace(QR, "../../x"),
                good.replace("https://rzp.io", "javascript:rzp.io"), "[]", "<html>")) {
            stubFor(post(QR_CODES).willReturn(okJson(bad)));
            assertThatThrownBy(() -> gateway.createQr(p)).isInstanceOf(RazorpayException.class);
        }
        assertThat(stored(p).gatewayQr()).isNull();
    }

    // ---- drawing ----

    @Test
    void drawsTheQrItselfIfRazorpaySendsItsContent() throws Exception {
        String content = "upi://pay?pa=test.rzp@icici&pn=TestShop&tr=RZPabc&am=499.00&cu=INR&mode=15";
        PaymentRequest p = create("499");
        stubCreate(49900, "\"image_content\": \"" + content + "\",\n  ");
        GatewayQr qr = gateway.createQr(p).gatewayQr();
        byte[] png = RazorpayGateway.qrPng(qr, QrOptions.defaults()).orElseThrow();
        String scanned = new MultiFormatReader().decode(new BinaryBitmap(new HybridBinarizer(
                new BufferedImageLuminanceSource(ImageIO.read(new ByteArrayInputStream(png)))))).getText();
        assertThat(scanned).isEqualTo(content);
        assertThat(RazorpayGateway.qrSvg(qr, QrOptions.defaults()).orElseThrow()).startsWith("<svg");
    }

    @Test
    void withoutContentTheImageUrlIsLeft() {
        PaymentRequest p = create("499");
        stubCreate(49900);
        GatewayQr qr = gateway.createQr(p).gatewayQr();
        assertThat(RazorpayGateway.qrPng(qr, QrOptions.defaults())).isEmpty();
        assertThat(RazorpayGateway.qrSvg(qr, QrOptions.defaults())).isEmpty();
        assertThat(qr.imageUrl()).isEqualTo("https://rzp.io/i/BWcUVrLp");
    }

    // ---- close ----

    @Test
    void closesOnlyAnOpenQr() {
        PaymentRequest p = create("499");
        gateway.closeQr(p);                                         // no QR code yet
        verify(0, postRequestedFor(anyUrl()));
        stubCreate(49900);
        PaymentRequest withQr = gateway.createQr(p);
        gateway.closeQr(withQr);
        verify(1, postRequestedFor(urlEqualTo(CLOSE)));
        clock.advance(Duration.ofMinutes(31));                      // Razorpay closed it by itself
        gateway.closeQr(withQr);
        verify(1, postRequestedFor(urlEqualTo(CLOSE)));
    }

    // ---- fetch payments ----

    @Test
    void readsTheDocSampleOfFetchedPayments() {
        stubFor(get(urlPathEqualTo(PAYMENTS)).willReturn(okJson(Samples.doc("fetch-payments-response.json"))));
        List<RazorpayPayment> fetched = client.fetchPayments(QR);
        assertThat(fetched).containsExactly(
                new RazorpayPayment("pay_HMtDKn3TnF4D8x", new BigDecimal("5.00"), "INR", "captured"),
                new RazorpayPayment("pay_HMsr242ZnaLumA", new BigDecimal("10.00"), "INR", "refunded"));
        assertThat(fetched).extracting(RazorpayPayment::isReceived).containsExactly(true, false);
        verify(getRequestedFor(urlEqualTo(PAYMENTS + "?count=100")));
    }

    @Test
    void missedWebhookIsFoundByAsking() {
        PaymentRequest p = create("5");
        assertThat(gateway.checkPayments(p)).isEqualTo(p);          // no QR code: nothing to ask
        stubCreate(500);
        PaymentRequest withQr = gateway.createQr(p);
        stubFor(get(urlPathEqualTo(PAYMENTS)).willReturn(okJson("{\"items\": []}")));
        assertThat(gateway.checkPayments(withQr)).isEqualTo(withQr);

        stubFor(get(urlPathEqualTo(PAYMENTS)).willReturn(okJson(Samples.doc("fetch-payments-response.json"))));
        PaymentRequest paid = gateway.checkPayments(withQr);
        assertThat(paid.status()).isEqualTo(PaymentStatus.PAID);
        assertThat(paid.reviews()).isEmpty();                       // the refunded one is not a payment
        assertThat(paid.confirmation().source()).isEqualTo(PaymentSource.GATEWAY_API);

        // The webhook for the same payment arrives after all.
        String body = Samples.credited(p.reference(), 500, "pay_HMtDKn3TnF4D8x");
        new RazorpayWebhookHandler(new RazorpayWebhookVerifier(Samples.WEBHOOK_SECRET), store, payments)
                .handle(body.getBytes(StandardCharsets.UTF_8), Samples.sign(body, Samples.WEBHOOK_SECRET));
        assertThat(stored(p)).isEqualTo(paid);
    }

    // ---- errors ----

    @Test
    void errorResponsesKeepRazorpaysCodeAndDescription() {
        stubFor(post(QR_CODES).willReturn(aResponse().withStatus(401).withBody(ERROR)));
        PaymentRequest p = create("499");
        assertThatThrownBy(() -> gateway.createQr(p)).isInstanceOfSatisfying(RazorpayException.class, e -> {
            assertThat(e.getStatusCode()).isEqualTo(401);
            assertThat(e.getCode()).isEqualTo("BAD_REQUEST_ERROR");
            assertThat(e.getDescription()).isEqualTo("The api key provided is invalid");
            assertThat(e).hasMessageNotContaining(Samples.KEY_SECRET).hasMessageNotContaining("Basic");
        });
        assertThat(stored(p)).isEqualTo(p);
    }

    @ParameterizedTest
    @ValueSource(ints = {302, 400, 500, 502})
    void errorPagesThatAreNotJsonWork(int status) {
        stubFor(post(QR_CODES).willReturn(aResponse().withStatus(status).withBody("<html>oops</html>")
                .withHeader("Location", "https://example.invalid/")));
        assertThatThrownBy(() -> gateway.createQr(create("499"))).isInstanceOfSatisfying(RazorpayException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(status));
    }

    @Test
    void creatingAndClosingAreNeverRepeated() {
        stubFor(post(QR_CODES).willReturn(aResponse().withStatus(503)));
        stubFor(post(CLOSE).willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER)));
        assertThatThrownBy(() -> gateway.createQr(create("499"))).isInstanceOf(RazorpayException.class);
        assertThatThrownBy(() -> client.closeQr(QR)).isInstanceOf(RazorpayException.class);
        verify(1, postRequestedFor(urlEqualTo(QR_CODES)));
        verify(1, postRequestedFor(urlEqualTo(CLOSE)));
    }

    private static MappingBuilder fetch(String from, String to) {
        return get(urlPathEqualTo(PAYMENTS)).inScenario("retry").whenScenarioStateIs(from).willSetStateTo(to);
    }

    @Test
    void readingIsRepeatedAfterTemporaryErrors() {
        stubFor(fetch(Scenario.STARTED, "second").willReturn(aResponse().withStatus(500)));
        stubFor(fetch("second", "third").willReturn(aResponse().withStatus(429)));
        stubFor(fetch("third", "done").willReturn(okJson("{\"items\": []}")));
        assertThat(client.fetchPayments(QR)).isEmpty();
        verify(3, getRequestedFor(urlPathEqualTo(PAYMENTS)));
    }

    @Test
    void readingStopsAfterThreeTriesAndDoesNotRepeatOtherErrors() {
        stubFor(get(urlPathEqualTo(PAYMENTS)).willReturn(aResponse().withStatus(503)));
        assertThatThrownBy(() -> client.fetchPayments(QR)).isInstanceOf(RazorpayException.class);
        verify(3, getRequestedFor(urlPathEqualTo(PAYMENTS)));
        stubFor(get(urlPathEqualTo(PAYMENTS)).willReturn(aResponse().withStatus(400).withBody(ERROR)));
        assertThatThrownBy(() -> client.fetchPayments(QR)).isInstanceOf(RazorpayException.class);
        verify(4, getRequestedFor(urlPathEqualTo(PAYMENTS)));
    }

    @Test
    void timeoutsCoverSlowAnswersAndSlowBodies(WireMockRuntimeInfo wireMock) {
        RazorpayClient impatient = client(wireMock.getHttpBaseUrl()).connectTimeout(Duration.ofMillis(200))
                .readTimeout(Duration.ofMillis(300)).build();
        stubFor(post(CLOSE).willReturn(okJson("{}").withFixedDelay(5000)));
        assertThatThrownBy(() -> impatient.closeQr(QR)).isInstanceOf(RazorpayException.class);
        stubFor(post(CLOSE).willReturn(okJson("{\"a\": \"" + "x".repeat(1000) + "\"}")
                .withChunkedDribbleDelay(10, 5000)));
        long start = System.nanoTime();
        assertThatThrownBy(() -> impatient.closeQr(QR)).isInstanceOf(RazorpayException.class);
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(3));
    }

    // ---- settings ----

    @Test
    void badSettingsAreReportedTogetherWithoutTheSecret() {
        assertThatThrownBy(() -> RazorpayClient.builder(" ", "secret with spaces").baseUrl("http://api.razorpay.com")
                .readTimeout(Duration.ZERO).build()).isInstanceOfSatisfying(QrIvoException.class, e -> {
                    assertThat(e.getErrors()).hasSize(4);
                    assertThat(e).hasMessageNotContaining("secret with spaces");
                });
        assertThatThrownBy(() -> RazorpayClient.builder(null, null).build()).isInstanceOf(QrIvoException.class);
        assertThat(RazorpayClient.builder(Samples.KEY_ID, Samples.KEY_SECRET).build().toString())
                .doesNotContain(Samples.KEY_SECRET);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "qr_", "pay_123", "qr_a/../b", "qr_a?x=1"})
    void badQrIdsNeverReachTheUrl(String id) {
        assertThatThrownBy(() -> client.closeQr(id)).isInstanceOf(QrIvoException.class);
        assertThatThrownBy(() -> client.fetchPayments(id)).isInstanceOf(QrIvoException.class);
    }

    @Test
    void fractionsOfAPaisaAreNeverSent() {
        assertThatThrownBy(() -> client.createQr(new BigDecimal("1.001"), "x", clock.instant(), Map.of()))
                .isInstanceOf(ArithmeticException.class);
        verify(0, postRequestedFor(anyUrl()));
    }
}
