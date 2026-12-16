package io.github.tejes49.qrivo.spring.payments;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.client.j2se.BufferedImageLuminanceSource;
import com.google.zxing.common.HybridBinarizer;
import io.github.tejes49.qrivo.payments.InMemoryPaymentStore;
import io.github.tejes49.qrivo.payments.PaymentRequest;
import io.github.tejes49.qrivo.payments.PaymentService;
import io.github.tejes49.qrivo.payments.PaymentSource;
import io.github.tejes49.qrivo.payments.PaymentStatus;
import io.github.tejes49.qrivo.payments.PaymentStore;
import io.github.tejes49.qrivo.razorpay.RazorpayGateway;
import io.github.tejes49.qrivo.razorpay.RazorpayWebhookVerifier;
import io.github.tejes49.qrivo.spring.QrIvoAutoConfiguration;
import io.github.tejes49.qrivo.spring.QrIvoWebAutoConfiguration;
import io.github.tejes49.qrivo.spring.web.QrIvoController;
import io.github.tejes49.qrivo.spring.web.QrIvoPaymentsController;
import io.github.tejes49.qrivo.spring.web.QrIvoRazorpayWebhookController;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.assertj.AssertableWebApplicationContext;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.EventListener;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static io.github.tejes49.qrivo.spring.payments.TestSupport.KEY_ID;
import static io.github.tejes49.qrivo.spring.payments.TestSupport.KEY_SECRET;
import static io.github.tejes49.qrivo.spring.payments.TestSupport.WEBHOOK_SECRET;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class QrIvoPaymentsWebTest {

    private static final String QR_ID = "qr_FakeQr0001";
    private static final String RAZORPAY_LINK = "upi://pay?pa=razorpay.fake@icici&pn=Fake%20Store&tr=RZP1&am=499.00&cu=INR";
    private static final String WEBHOOK = "/qr-ivo/webhooks/razorpay";

    private static WireMockServer razorpay;

    @BeforeAll
    static void startFakeRazorpay() {
        razorpay = new WireMockServer(WireMockConfiguration.options().dynamicPort());
        razorpay.start();
    }

    @AfterAll
    static void stopFakeRazorpay() {
        razorpay.stop();
    }

    @BeforeEach
    void resetFakeRazorpay() {
        razorpay.resetAll();
    }

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    static class MvcConfig {
    }

    /** Collects qr-ivo's events, like an app's {@code @EventListener}. */
    static class Events {
        final List<Object> received = new CopyOnWriteArrayList<>();

        @EventListener
        void paid(QrIvoPaymentPaidEvent event) {
            received.add(event);
        }

        @EventListener
        void expired(QrIvoPaymentExpiredEvent event) {
            received.add(event);
        }

        @EventListener
        void review(QrIvoPaymentNeedsReviewEvent event) {
            received.add(event);
        }
    }

    private final TestSupport.MutableClock clock = new TestSupport.MutableClock();

    private WebApplicationContextRunner runner() {
        return new WebApplicationContextRunner()
                .withUserConfiguration(MvcConfig.class)
                .withConfiguration(AutoConfigurations.of(QrIvoAutoConfiguration.class, QrIvoWebAutoConfiguration.class,
                        QrIvoPaymentsAutoConfiguration.class, QrIvoPaymentsWebAutoConfiguration.class))
                .withBean(Clock.class, () -> clock)
                .withBean(Events.class, Events::new)
                .withPropertyValues("qr-ivo.payee-vpa=shop@okaxis", "qr-ivo.payee-name=Test Shop",
                        "qr-ivo.payments.enabled=true", "qr-ivo.payments.scheduler-enabled=false");
    }

    private WebApplicationContextRunner razorpayRunner() {
        return runner().withPropertyValues("qr-ivo.razorpay.enabled=true", "qr-ivo.razorpay.key-id=" + KEY_ID,
                "qr-ivo.razorpay.key-secret=" + KEY_SECRET, "qr-ivo.razorpay.webhook-secret=" + WEBHOOK_SECRET,
                "qr-ivo.razorpay.base-url=" + razorpay.baseUrl());
    }

    private interface MvcTest {
        void run(AssertableWebApplicationContext context, MockMvc mvc) throws Exception;
    }

    private static void withMvc(WebApplicationContextRunner runner, MvcTest test) {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            test.run(context, MockMvcBuilders.webAppContextSetup(context).build());
        });
    }

    private static PaymentRequest create(AssertableWebApplicationContext context, String orderId) {
        return context.getBean(PaymentService.class).create(orderId, new BigDecimal("499"), "default").request();
    }

    private static String decode(byte[] png) throws Exception {
        BufferedImage image = ImageIO.read(new ByteArrayInputStream(png));
        return new MultiFormatReader().decode(
                new BinaryBitmap(new HybridBinarizer(new BufferedImageLuminanceSource(image))),
                Map.of(DecodeHintType.TRY_HARDER, Boolean.TRUE)).getText();
    }

    private static ResultActions expectCommonHeaders(ResultActions result) throws Exception {
        return result.andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"));
    }

    private static ResultActions expectError(ResultActions result, int status, String message) throws Exception {
        return expectCommonHeaders(result.andExpect(status().is(status))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(content().json("{\"error\":\"" + message + "\",\"errors\":[\"" + message + "\"]}")));
    }

    /** Every qr-ivo payment or webhook endpoint, as "METHOD path". */
    private static Set<String> paymentEndpoints(AssertableWebApplicationContext context) {
        Set<String> endpoints = new TreeSet<>();
        Map<RequestMappingInfo, HandlerMethod> methods =
                context.getBean(RequestMappingHandlerMapping.class).getHandlerMethods();
        methods.forEach((info, handler) -> {
            for (String path : info.getPatternValues()) {
                if (path.contains("/payments") || path.contains("/webhooks")) {
                    String verbs = info.getMethodsCondition().getMethods().toString();
                    endpoints.add(verbs + " " + path);
                }
            }
        });
        return endpoints;
    }

    // ---------- without a gateway ----------

    @Nested
    class WithoutGateway {

        @Test
        void statusGivesOnlyTheStatusWord() {
            withMvc(runner(), (context, mvc) -> {
                PaymentRequest request = create(context, "ORD1");
                expectCommonHeaders(mvc.perform(get("/qr-ivo/payments/" + request.id() + "/status"))
                        .andExpect(status().isOk())
                        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON)))
                        .andExpect(content().string("{\"status\":\"PENDING\"}"));

                context.getBean(PaymentService.class).confirmManually(request.id(), "Seen in the bank app");
                mvc.perform(get("/qr-ivo/payments/" + request.id() + "/status"))
                        .andExpect(content().string("{\"status\":\"PAID\"}"));
            });
        }

        @Test
        void unknownOrOddIdsGive404WithoutEchoingThem() {
            withMvc(runner(), (context, mvc) -> {
                create(context, "ORD1");
                for (String id : List.of("nope", "x".repeat(65), "a%20b", "<script>")) {
                    for (String what : List.of("status", "qr")) {
                        String body = expectError(mvc.perform(get("/qr-ivo/payments/{id}/" + what, id)), 404,
                                "Unknown payment").andReturn().getResponse().getContentAsString();
                        assertThat(body).doesNotContain("script").doesNotContain("nope");
                    }
                }
            });
        }

        @Test
        void orderIdAndReferenceAreNotIds() {
            withMvc(runner(), (context, mvc) -> {
                PaymentRequest request = create(context, "ORD1");
                expectError(mvc.perform(get("/qr-ivo/payments/ORD1/status")), 404, "Unknown payment");
                expectError(mvc.perform(get("/qr-ivo/payments/" + request.reference() + "/qr")), 404,
                        "Unknown payment");
            });
        }

        @Test
        void qrScansBackToThePaymentServiceLink() {
            withMvc(runner(), (context, mvc) -> {
                PaymentRequest request = create(context, "ORD1");
                byte[] png = expectCommonHeaders(mvc.perform(get("/qr-ivo/payments/" + request.id() + "/qr")))
                        .andExpect(status().isOk()).andExpect(content().contentType(MediaType.IMAGE_PNG))
                        .andReturn().getResponse().getContentAsByteArray();
                assertThat(decode(png)).isEqualTo(context.getBean(PaymentService.class).link(request))
                        .contains("tr=" + request.reference()).contains("am=499.00");

                String svg = mvc.perform(get("/qr-ivo/payments/" + request.id() + "/qr").param("format", "svg")
                                .param("size", "200"))
                        .andExpect(status().isOk()).andExpect(content().contentType("image/svg+xml"))
                        .andReturn().getResponse().getContentAsString();
                assertThat(svg).startsWith("<svg").contains("width=\"200\"");
            });
        }

        @Test
        void badSizeOrFormatGive400WithEveryProblem() {
            withMvc(runner(), (context, mvc) -> {
                PaymentRequest request = create(context, "ORD1");
                expectCommonHeaders(mvc.perform(get("/qr-ivo/payments/" + request.id() + "/qr")
                                .param("size", "5000").param("format", "gif")))
                        .andExpect(status().isBadRequest())
                        .andExpect(content().json("{\"errors\":[\"Invalid format 'gif': expected png or svg\","
                                + "\"Size 5000 is too large; max is 1000\"]}"));
            });
        }

        @Test
        void requestsThatCanNoLongerBePaidGive410() {
            withMvc(runner(), (context, mvc) -> {
                PaymentService payments = context.getBean(PaymentService.class);
                PaymentRequest cancelled = payments.cancel(create(context, "ORD1").id());
                PaymentRequest paid = payments.confirmManually(create(context, "ORD2").id(), "Cash");
                PaymentRequest overdue = create(context, "ORD3");
                clock.advance(Duration.ofMinutes(35).plusSeconds(1));   // overdue, but not yet expired by the job
                for (PaymentRequest r : List.of(cancelled, paid, overdue)) {
                    expectError(mvc.perform(get("/qr-ivo/payments/" + r.id() + "/qr")), 410,
                            "This payment can no longer be paid");
                }
                payments.expireOverdue(clock.instant());
                expectError(mvc.perform(get("/qr-ivo/payments/" + overdue.id() + "/qr")), 410,
                        "This payment can no longer be paid");
            });
        }

        @Test
        void noEndpointCreatesOrConfirmsPayments() {
            withMvc(runner(), (context, mvc) -> {
                assertThat(paymentEndpoints(context)).containsExactly(
                        "[GET] /qr-ivo/payments/{id}/qr", "[GET] /qr-ivo/payments/{id}/status");
                PaymentRequest request = create(context, "ORD1");
                for (String path : List.of("/qr-ivo/payments", "/qr-ivo/payments/" + request.id(),
                        "/qr-ivo/payments/" + request.id() + "/confirm", "/qr-ivo/payments/" + request.id() + "/status",
                        WEBHOOK)) {
                    int status = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                            .post(path).contentType(MediaType.APPLICATION_JSON).content("{\"amount\":1}"))
                            .andReturn().getResponse().getStatus();
                    assertThat(status).as("POST " + path).isIn(404, 405);
                }
                assertThat(context.getBean(PaymentStore.class).findById(request.id()).orElseThrow().status())
                        .isEqualTo(PaymentStatus.PENDING);
            });
        }

        @Test
        void aCustomBasePathMovesTheEndpoints() {
            withMvc(runner().withPropertyValues("qr-ivo.web.base-path=/pay"), (context, mvc) -> {
                PaymentRequest request = create(context, "ORD1");
                mvc.perform(get("/pay/payments/" + request.id() + "/status")).andExpect(status().isOk());
            });
        }

        @Test
        void turningTheWebOffRemovesTheEndpointsButKeepsTheService() {
            runner().withPropertyValues("qr-ivo.web.enabled=false").run(context -> assertThat(context)
                    .hasNotFailed().hasSingleBean(PaymentService.class)
                    .doesNotHaveBean(QrIvoPaymentsController.class).doesNotHaveBean(QrIvoRazorpayWebhookController.class));
        }

        @Test
        void withoutPaymentsTheOldEndpointsAreAllThereIs() {
            withMvc(runner().withPropertyValues("qr-ivo.payments.enabled=false"), (context, mvc) -> {
                assertThat(context).doesNotHaveBean(QrIvoPaymentsController.class);
                assertThat(paymentEndpoints(context)).isEmpty();
                mvc.perform(get("/qr-ivo/qr").param("amount", "1")).andExpect(status().isOk());
            });
        }

        @Test
        void aQrCodeOnlyAppServesItsQrCodesWithoutTheOptionalModules() {
            withMvc(runner().withPropertyValues("qr-ivo.payments.enabled=false")
                    .withClassLoader(QrIvoPaymentsAutoConfigurationTest.WITHOUT_OPTIONAL_MODULES), (context, mvc) -> {
                assertThat(paymentEndpoints(context)).isEmpty();
                byte[] png = mvc.perform(get("/qr-ivo/qr").param("amount", "499").param("note", "Order 1"))
                        .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
                assertThat(decode(png)).isEqualTo("upi://pay?pa=shop@okaxis&pn=Test%20Shop&tn=Order%201&am=499.00&cu=INR");
            });
        }
    }

    // ---------- with Razorpay ----------

    @Nested
    class WithRazorpay {

        private void stubCreate(String imageContent, Duration closesIn) {
            razorpay.stubFor(post("/v1/payments/qr_codes").willReturn(okJson(
                    TestSupport.qrCreated(QR_ID, 49900, clock.instant().plus(closesIn), imageContent))));
        }

        private PaymentRequest createWithQr(AssertableWebApplicationContext context, String imageContent) {
            stubCreate(imageContent, Duration.ofMinutes(30));
            return context.getBean(RazorpayGateway.class).createQr(create(context, "ORD1"));
        }

        private ResultActions webhook(MockMvc mvc, String body, String signature) throws Exception {
            var request = org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(WEBHOOK)
                    .contentType(MediaType.APPLICATION_JSON).content(body.getBytes(StandardCharsets.UTF_8));
            if (signature != null) {
                request.header(RazorpayWebhookVerifier.SIGNATURE_HEADER, signature);
            }
            return mvc.perform(request);
        }

        @Test
        void qrShowsOnlyTheRazorpayQr() {
            withMvc(razorpayRunner(), (context, mvc) -> {
                PaymentRequest request = createWithQr(context, RAZORPAY_LINK);
                byte[] png = mvc.perform(get("/qr-ivo/payments/" + request.id() + "/qr"))
                        .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
                assertThat(decode(png)).isEqualTo(RAZORPAY_LINK)
                        .isEqualTo(request.gatewayQr().content())
                        .isNotEqualTo(context.getBean(PaymentService.class).link(request));
            });
        }

        @Test
        void withOnlyAnImageUrlTheQrRedirectsToIt() {
            withMvc(razorpayRunner(), (context, mvc) -> {
                PaymentRequest request = createWithQr(context, null);
                expectCommonHeaders(mvc.perform(get("/qr-ivo/payments/" + request.id() + "/qr")))
                        .andExpect(status().isFound())
                        .andExpect(header().string("Location", "https://rzp.io/i/FakeImage"));
            });
        }

        @Test
        void withoutARazorpayQrTheAnswerIs503AndNeverTheDirectLink() {
            withMvc(razorpayRunner(), (context, mvc) -> {
                PaymentRequest request = create(context, "ORD1");
                String body = expectError(mvc.perform(get("/qr-ivo/payments/" + request.id() + "/qr")), 503,
                        "The payment gateway's QR code is not ready; try again later")
                        .andReturn().getResponse().getContentAsString();
                assertThat(body).doesNotContain("upi://").doesNotContain("shop@okaxis");
            });
        }

        @Test
        void aClosedRazorpayQrGives410WhileTheRequestIsStillPending() {
            withMvc(razorpayRunner(), (context, mvc) -> {
                PaymentRequest request = createWithQr(context, RAZORPAY_LINK);
                clock.advance(Duration.ofMinutes(30));
                expectError(mvc.perform(get("/qr-ivo/payments/" + request.id() + "/qr")), 410,
                        "This payment can no longer be paid");
                mvc.perform(get("/qr-ivo/payments/" + request.id() + "/status"))
                        .andExpect(content().string("{\"status\":\"PENDING\"}"));
            });
        }

        @Test
        void theWebhookIsTheOnlyExtraEndpoint() {
            withMvc(razorpayRunner(), (context, mvc) -> assertThat(paymentEndpoints(context)).containsExactly(
                    "[GET] /qr-ivo/payments/{id}/qr", "[GET] /qr-ivo/payments/{id}/status", "[POST] " + WEBHOOK));
        }

        @Test
        void aSignedWebhookMarksTheRequestPaidAndPublishesTheEvent() {
            withMvc(razorpayRunner(), (context, mvc) -> {
                PaymentRequest request = createWithQr(context, RAZORPAY_LINK);
                String body = TestSupport.credited(QR_ID, request.reference(), 49900, "pay_Fake0001");
                expectCommonHeaders(webhook(mvc, body, TestSupport.sign(body, WEBHOOK_SECRET)))
                        .andExpect(status().isOk()).andExpect(content().json("{\"status\":\"RECORDED\"}"));

                PaymentRequest stored = context.getBean(PaymentStore.class).findById(request.id()).orElseThrow();
                assertThat(stored.status()).isEqualTo(PaymentStatus.PAID);
                assertThat(stored.confirmation().source()).isEqualTo(PaymentSource.GATEWAY_WEBHOOK);
                assertThat(stored.confirmation().externalId()).isEqualTo("pay_Fake0001");
                assertThat(stored.notifiedAt()).as("the listener succeeded").isNotNull();
                assertThat(context.getBean(Events.class).received).singleElement()
                        .isInstanceOfSatisfying(QrIvoPaymentPaidEvent.class, event -> {
                            assertThat(event.payment().id()).isEqualTo(request.id());
                            assertThat(event.payment().status()).isEqualTo(PaymentStatus.PAID);
                        });

                webhook(mvc, body, TestSupport.sign(body, WEBHOOK_SECRET)).andExpect(status().isOk());
                assertThat(context.getBean(Events.class).received).as("Razorpay's retry changes nothing").hasSize(1);
            });
        }

        @Test
        void badSignaturesGive400AndChangeNothing() {
            withMvc(razorpayRunner(), (context, mvc) -> {
                PaymentRequest request = createWithQr(context, RAZORPAY_LINK);
                String body = TestSupport.credited(QR_ID, request.reference(), 49900, "pay_Fake0001");
                String signature = TestSupport.sign(body, WEBHOOK_SECRET);
                String message = "Missing or invalid X-Razorpay-Signature";

                expectError(webhook(mvc, body, null), 400, message);
                expectError(webhook(mvc, body, TestSupport.sign(body, "another-secret")), 400, message);
                expectError(webhook(mvc, body.replace("49900", "49901"), signature), 400, message);
                expectError(webhook(mvc, body.replaceAll("\\s+", ""), signature), 400, message);
                expectError(webhook(mvc, body, signature.toUpperCase()), 400, message);

                assertThat(context.getBean(PaymentStore.class).findById(request.id()).orElseThrow())
                        .isEqualTo(request);
                assertThat(context.getBean(Events.class).received).isEmpty();
            });
        }

        @Test
        void theSignatureIsCheckedBeforeTheBodyIsParsed() {
            withMvc(razorpayRunner(), (context, mvc) -> {
                String notJson = "this is { not json";
                expectError(webhook(mvc, notJson, "00"), 400, "Missing or invalid X-Razorpay-Signature");
                expectError(webhook(mvc, notJson, TestSupport.sign(notJson, WEBHOOK_SECRET)), 500,
                        "Could not handle the webhook");
            });
        }

        @Test
        void otherEventsAreAcceptedAndIgnored() {
            withMvc(razorpayRunner(), (context, mvc) -> {
                String body = "{\"entity\":\"event\",\"event\":\"payment.captured\",\"payload\":{}}";
                webhook(mvc, body, TestSupport.sign(body, WEBHOOK_SECRET))
                        .andExpect(status().isOk()).andExpect(content().json("{\"status\":\"IGNORED\"}"));
            });
        }

        @Test
        void aHugeBodyIsRefusedBeforeItIsChecked() {
            withMvc(razorpayRunner(), (context, mvc) -> {
                String huge = "x".repeat(1024 * 1024 + 1);
                expectError(webhook(mvc, huge, TestSupport.sign(huge, WEBHOOK_SECRET)), 413,
                        "Webhook body is larger than 1048576 bytes");
            });
        }

        @Test
        void ifRecordingFailsTheAnswerIs500SoRazorpaySendsItAgain() {
            AtomicBoolean down = new AtomicBoolean(true);
            withMvc(razorpayRunner().withBean(PaymentStore.class, () -> new FailingStore(down)), (context, mvc) -> {
                PaymentRequest request = createWithQr(context, RAZORPAY_LINK);
                String body = TestSupport.credited(QR_ID, request.reference(), 49900, "pay_Fake0001");
                String signature = TestSupport.sign(body, WEBHOOK_SECRET);

                String error = expectError(webhook(mvc, body, signature), 500, "Could not handle the webhook")
                        .andReturn().getResponse().getContentAsString();
                assertThat(error).doesNotContain("database");
                down.set(false);
                webhook(mvc, body, signature).andExpect(status().isOk());
                assertThat(context.getBean(PaymentStore.class).findById(request.id()).orElseThrow().status())
                        .isEqualTo(PaymentStatus.PAID);
            });
        }

        @Test
        void withoutRazorpayThereIsNoWebhookEndpoint() {
            withMvc(runner(), (context, mvc) -> {
                assertThat(context).doesNotHaveBean(QrIvoRazorpayWebhookController.class);
                String body = "{}";
                int status = webhook(mvc, body, TestSupport.sign(body, WEBHOOK_SECRET)).andReturn().getResponse()
                        .getStatus();
                assertThat(status).isIn(404, 405);
            });
        }
    }

    // ---------- qr-ivo.web.direct-links.enabled ----------

    @Nested
    class DirectLinks {

        private static final String PROPERTY = "qr-ivo.web.direct-links.enabled";

        /** Runs the test and returns the warnings that QrIvoWebAutoConfiguration logged. */
        private List<String> warnings(WebApplicationContextRunner runner, MvcTest test) {
            List<String> warnings = new CopyOnWriteArrayList<>();
            Handler handler = new Handler() {
                @Override
                public void publish(LogRecord record) {
                    if (record.getLevel().intValue() >= Level.WARNING.intValue()) {
                        warnings.add(record.getMessage());
                    }
                }

                @Override
                public void flush() {
                }

                @Override
                public void close() {
                }
            };
            Logger logger = Logger.getLogger(QrIvoWebAutoConfiguration.class.getName());
            logger.addHandler(handler);
            try {
                withMvc(runner, test);
            } finally {
                logger.removeHandler(handler);
            }
            return warnings;
        }

        private void expectDirectLinks(MockMvc mvc, int status) throws Exception {
            mvc.perform(get("/qr-ivo/qr").param("amount", "499")).andExpect(status().is(status));
            mvc.perform(get("/qr-ivo/link").param("amount", "499")).andExpect(status().is(status));
        }

        @Test
        void onByDefaultWithoutRazorpay() {
            List<String> warnings = warnings(runner(), (context, mvc) -> expectDirectLinks(mvc, 200));
            assertThat(warnings).isEmpty();
            withMvc(runner().withPropertyValues("qr-ivo.razorpay.enabled=false"),
                    (context, mvc) -> expectDirectLinks(mvc, 200));
        }

        @Test
        void offByDefaultWithRazorpayWhileTheOtherEndpointsWork() {
            List<String> warnings = warnings(razorpayRunner(), (context, mvc) -> {
                assertThat(context).doesNotHaveBean(QrIvoController.class);
                expectDirectLinks(mvc, 404);
                expectPaymentEndpointsWork(context, mvc);
            });
            assertThat(warnings).isEmpty();
        }

        @Test
        void turnedOnWithRazorpayTheyWorkAndAWarningIsLogged() {
            List<String> warnings = warnings(razorpayRunner().withPropertyValues(PROPERTY + "=true"),
                    (context, mvc) -> {
                        expectDirectLinks(mvc, 200);
                        expectPaymentEndpointsWork(context, mvc);
                    });
            assertThat(warnings).singleElement().asString().contains(PROPERTY, "Razorpay", "/qr-ivo/qr",
                    "/qr-ivo/link", "never confirms them").doesNotContain(KEY_SECRET).doesNotContain(WEBHOOK_SECRET);
        }

        @Test
        void turnedOffWithoutRazorpayOnlyTheyDisappear() {
            List<String> warnings = warnings(runner().withPropertyValues(PROPERTY + "=false"), (context, mvc) -> {
                expectDirectLinks(mvc, 404);
                PaymentRequest request = create(context, "ORD1");
                mvc.perform(get("/qr-ivo/payments/" + request.id() + "/qr")).andExpect(status().isOk());
                mvc.perform(get("/qr-ivo/payments/" + request.id() + "/status")).andExpect(status().isOk());
            });
            assertThat(warnings).isEmpty();
        }

        @Test
        void anEmptyValueMeansTheDefault() {
            withMvc(runner().withPropertyValues(PROPERTY + "="), (context, mvc) -> expectDirectLinks(mvc, 200));
            withMvc(razorpayRunner().withPropertyValues(PROPERTY + "="),
                    (context, mvc) -> expectDirectLinks(mvc, 404));
        }

        @Test
        void webEnabledFalseStillTurnsEverythingOff() {
            List<String> warnings = warnings(razorpayRunner().withPropertyValues("qr-ivo.web.enabled=false",
                    PROPERTY + "=true"), (context, mvc) -> {
                expectDirectLinks(mvc, 404);
                assertThat(paymentEndpoints(context)).isEmpty();
            });
            assertThat(warnings).isEmpty();
        }

        @Test
        void aBadMaxSizeStillStopsTheAppWhenTheyAreOff() {
            for (String maxSize : List.of("5000", "200")) {     // out of range; below qr-ivo.qr.size
                razorpayRunner().withPropertyValues("qr-ivo.web.max-size=" + maxSize).run(context ->
                        assertThat(context).hasFailed().getFailure()
                                .hasStackTraceContaining("qr-ivo.web.max-size: " + maxSize));
            }
        }

        private void expectPaymentEndpointsWork(AssertableWebApplicationContext context, MockMvc mvc)
                throws Exception {
            razorpay.stubFor(post("/v1/payments/qr_codes").willReturn(okJson(TestSupport.qrCreated(QR_ID, 49900,
                    clock.instant().plus(Duration.ofMinutes(30)), RAZORPAY_LINK))));
            PaymentRequest request = context.getBean(RazorpayGateway.class).createQr(create(context, "ORD1"));
            mvc.perform(get("/qr-ivo/payments/" + request.id() + "/qr")).andExpect(status().isOk());
            String body = TestSupport.credited(QR_ID, request.reference(), 49900, "pay_Fake0001");
            mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(WEBHOOK)
                            .contentType(MediaType.APPLICATION_JSON).content(body.getBytes(StandardCharsets.UTF_8))
                            .header(RazorpayWebhookVerifier.SIGNATURE_HEADER, TestSupport.sign(body, WEBHOOK_SECRET)))
                    .andExpect(status().isOk());
            mvc.perform(get("/qr-ivo/payments/" + request.id() + "/status"))
                    .andExpect(content().string("{\"status\":\"PAID\"}"));
        }
    }

    /** A store whose changes fail while the database is "down". */
    static final class FailingStore extends DelegatingStore {
        private final AtomicBoolean down;

        FailingStore(AtomicBoolean down) {
            super(new InMemoryPaymentStore());
            this.down = down;
        }

        @Override
        public boolean transition(String id, PaymentStatus expectedStatus, long expectedVersion,
                                  PaymentRequest updated) {
            if (down.get() && updated.status() == PaymentStatus.PAID) {
                throw new IllegalStateException("database is down");
            }
            return super.transition(id, expectedStatus, expectedVersion, updated);
        }
    }

    /** Passes every call on. */
    static class DelegatingStore implements PaymentStore {
        private final PaymentStore delegate;

        DelegatingStore(PaymentStore delegate) {
            this.delegate = delegate;
        }

        @Override
        public boolean save(PaymentRequest request) {
            return delegate.save(request);
        }

        @Override
        public java.util.Optional<PaymentRequest> findById(String id) {
            return delegate.findById(id);
        }

        @Override
        public java.util.Optional<PaymentRequest> findByReference(String reference) {
            return delegate.findByReference(reference);
        }

        @Override
        public List<PaymentRequest> findByOrderId(String orderId) {
            return delegate.findByOrderId(orderId);
        }

        @Override
        public List<PaymentRequest> findPendingExpiredBefore(java.time.Instant instant) {
            return delegate.findPendingExpiredBefore(instant);
        }

        @Override
        public List<PaymentRequest> findNotificationsDue(java.time.Instant instant) {
            return delegate.findNotificationsDue(instant);
        }

        @Override
        public List<PaymentRequest> findPendingWithGatewayQr() {
            return delegate.findPendingWithGatewayQr();
        }

        @Override
        public boolean transition(String id, PaymentStatus expectedStatus, long expectedVersion,
                                  PaymentRequest updated) {
            return delegate.transition(id, expectedStatus, expectedVersion, updated);
        }
    }
}
