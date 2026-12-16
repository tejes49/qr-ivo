package io.github.tejes49.qrivo.spring.payments;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import io.github.tejes49.qrivo.payments.PaymentRequest;
import io.github.tejes49.qrivo.payments.PaymentService;
import io.github.tejes49.qrivo.payments.PaymentSource;
import io.github.tejes49.qrivo.payments.PaymentStatus;
import io.github.tejes49.qrivo.payments.PaymentStore;
import io.github.tejes49.qrivo.razorpay.RazorpayGateway;
import io.github.tejes49.qrivo.razorpay.RazorpayWebhookVerifier;
import io.github.tejes49.qrivo.spring.QrIvoAutoConfiguration;
import io.github.tejes49.qrivo.spring.QrIvoWebAutoConfiguration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.assertj.AssertableWebApplicationContext;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.EventListener;
import org.springframework.http.MediaType;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.github.tejes49.qrivo.spring.payments.TestSupport.KEY_ID;
import static io.github.tejes49.qrivo.spring.payments.TestSupport.KEY_SECRET;
import static io.github.tejes49.qrivo.spring.payments.TestSupport.WEBHOOK_SECRET;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * A whole app with the JDBC store on H2 and Razorpay faked by WireMock: create, QR, webhook, event, and the
 * scheduler's jobs.
 */
class QrIvoPaymentsFlowTest {

    private static final String QR_ID = "qr_FakeFlow001";
    private static final String QR_LINK = "upi://pay?pa=razorpay.fake@icici&pn=Fake&tr=RZP9&am=499.00&cu=INR";
    private static final String QR_CODES = "/v1/payments/qr_codes";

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
        razorpay.stubFor(post(QR_CODES + "/" + QR_ID + "/close").willReturn(okJson("{\"id\":\"" + QR_ID
                + "\",\"status\":\"closed\"}")));
        razorpay.stubFor(get(urlPathEqualTo(QR_CODES + "/" + QR_ID + "/payments"))
                .willReturn(okJson("{\"entity\":\"collection\",\"count\":0,\"items\":[]}")));
    }

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    static class MvcConfig {
    }

    /**
     * Like an app's own listener: marks the order as paid. It reads the payment through its own connection,
     * so it only sees what was committed.
     */
    static class OrderListener {
        final DataSource dataSource;
        final List<String> seen = new CopyOnWriteArrayList<>();
        final AtomicInteger failuresLeft = new AtomicInteger();

        OrderListener(DataSource dataSource) {
            this.dataSource = dataSource;
        }

        @EventListener
        void paid(QrIvoPaymentPaidEvent event) throws SQLException {
            if (failuresLeft.getAndDecrement() > 0) {
                throw new IllegalStateException("order database is down");
            }
            seen.add("PAID " + event.payment().orderId() + ", committed: " + committedStatus(event.payment().id()));
        }

        @EventListener
        void expired(QrIvoPaymentExpiredEvent event) throws SQLException {
            seen.add("EXPIRED " + event.payment().orderId() + ", committed: " + committedStatus(event.payment().id()));
        }

        String committedStatus(String id) throws SQLException {
            return column(dataSource, id, "status");
        }
    }

    static String column(DataSource dataSource, String id, String column) throws SQLException {
        try (Connection c = dataSource.getConnection();
             PreparedStatement ps = c.prepareStatement("SELECT " + column + " FROM qr_ivo_payment WHERE id = ?")) {
            ps.setString(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        }
    }

    private final TestSupport.MutableClock clock = new TestSupport.MutableClock();
    private final DataSource dataSource = TestSupport.h2(null, "schema-h2.sql");
    private final OrderListener orders = new OrderListener(dataSource);

    private WebApplicationContextRunner app() {
        return new WebApplicationContextRunner()
                .withUserConfiguration(MvcConfig.class)
                .withConfiguration(AutoConfigurations.of(QrIvoAutoConfiguration.class, QrIvoWebAutoConfiguration.class,
                        QrIvoPaymentsAutoConfiguration.class, QrIvoPaymentsWebAutoConfiguration.class))
                .withBean(Clock.class, () -> clock)
                .withBean(DataSource.class, () -> dataSource)
                .withBean(OrderListener.class, () -> orders)
                .withPropertyValues("qr-ivo.payee-vpa=shop@okaxis", "qr-ivo.payee-name=Test Shop",
                        "qr-ivo.payments.enabled=true", "qr-ivo.payments.store=jdbc",
                        "qr-ivo.payments.scheduler-enabled=false",
                        "qr-ivo.razorpay.enabled=true", "qr-ivo.razorpay.key-id=" + KEY_ID,
                        "qr-ivo.razorpay.key-secret=" + KEY_SECRET, "qr-ivo.razorpay.webhook-secret=" + WEBHOOK_SECRET,
                        "qr-ivo.razorpay.base-url=" + razorpay.baseUrl());
    }

    private interface AppTest {
        void run(AssertableWebApplicationContext context, MockMvc mvc) throws Exception;
    }

    private void withApp(AppTest test) {
        app().run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(PaymentStore.class)).isInstanceOf(JdbcPaymentStore.class);
            test.run(context, MockMvcBuilders.webAppContextSetup(context).build());
        });
    }

    /** What an app's checkout does: create the request, then the Razorpay QR code for it. */
    private PaymentRequest checkout(AssertableWebApplicationContext context, Duration razorpayClosesIn) {
        razorpay.stubFor(post(QR_CODES).willReturn(okJson(
                TestSupport.qrCreated(QR_ID, 49900, clock.instant().plus(razorpayClosesIn), QR_LINK))));
        PaymentRequest request = context.getBean(PaymentService.class)
                .create("ORD1", new BigDecimal("499"), "default", "2 bags of cement").request();
        return context.getBean(RazorpayGateway.class).createQr(request);
    }

    private static void sendWebhook(MockMvc mvc, String body, int expectedStatus) throws Exception {
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post("/qr-ivo/webhooks/razorpay").contentType(MediaType.APPLICATION_JSON)
                        .content(body.getBytes(StandardCharsets.UTF_8))
                        .header(RazorpayWebhookVerifier.SIGNATURE_HEADER, TestSupport.sign(body, WEBHOOK_SECRET)))
                .andExpect(status().is(expectedStatus));
    }

    @Test
    void createQrWebhookPaidEvent() {
        withApp((context, mvc) -> {
            PaymentRequest request = checkout(context, Duration.ofMinutes(30));
            mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                            .get("/qr-ivo/payments/" + request.id() + "/qr"))
                    .andExpect(status().isOk()).andExpect(content().contentType(MediaType.IMAGE_PNG));
            assertThat(column(dataSource, request.id(), "gateway_qr_content")).isEqualTo(QR_LINK);

            clock.advance(Duration.ofMinutes(3));
            sendWebhook(mvc, TestSupport.credited(QR_ID, request.reference(), 49900, "pay_Flow0001"), 200);

            assertThat(orders.seen).containsExactly("PAID ORD1, committed: PAID");
            assertThat(column(dataSource, request.id(), "notified_at")).isNotNull();
            mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                            .get("/qr-ivo/payments/" + request.id() + "/status"))
                    .andExpect(content().string("{\"status\":\"PAID\"}"));
        });
    }

    @Test
    void theEventComesAfterCommitEvenInsideTheAppsOwnTransaction() {
        withApp((context, mvc) -> {
            PaymentRequest request = checkout(context, Duration.ofMinutes(30));
            TransactionTemplate appTransaction = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
            appTransaction.executeWithoutResult(tx -> {
                context.getBean(PaymentService.class).markPaid(request.reference(), new BigDecimal("499.00"),
                        PaymentSource.GATEWAY_WEBHOOK, "pay_Flow0002");
                tx.setRollbackOnly();       // the app's own work fails afterwards
            });
            assertThat(orders.seen).containsExactly("PAID ORD1, committed: PAID");
            assertThat(column(dataSource, request.id(), "status")).as("not rolled back with the app's work")
                    .isEqualTo("PAID");
        });
    }

    @Test
    void aListenerThatFailsIsCalledAgainByTheSchedulerAndNotifiedAtIsStored() {
        withApp((context, mvc) -> {
            orders.failuresLeft.set(1);
            PaymentRequest request = checkout(context, Duration.ofMinutes(30));
            sendWebhook(mvc, TestSupport.credited(QR_ID, request.reference(), 49900, "pay_Flow0003"), 200);
            assertThat(orders.seen).isEmpty();
            assertThat(column(dataSource, request.id(), "status")).isEqualTo("PAID");
            assertThat(column(dataSource, request.id(), "pending_events")).isEqualTo("PAID");
            assertThat(column(dataSource, request.id(), "notified_at")).isNull();

            QrIvoPaymentScheduler scheduler = context.getBean(QrIvoPaymentScheduler.class);
            scheduler.expireAndRedeliver();
            assertThat(orders.seen).as("not due yet").isEmpty();

            clock.advance(Duration.ofMinutes(1));
            scheduler.expireAndRedeliver();
            assertThat(orders.seen).containsExactly("PAID ORD1, committed: PAID");
            assertThat(column(dataSource, request.id(), "pending_events")).isNull();
            assertThat(column(dataSource, request.id(), "notified_at")).isNotNull();
        });
    }

    @Test
    void theExpiryJobExpiresTheRequestAndClosesARazorpayQrThatIsStillOpen() {
        withApp((context, mvc) -> {
            // Razorpay may apply a later close_by than asked for; then the QR is still open at expiry.
            PaymentRequest request = checkout(context, Duration.ofMinutes(40));
            clock.advance(Duration.ofMinutes(35).plusSeconds(1));
            context.getBean(QrIvoPaymentScheduler.class).expireAndRedeliver();

            assertThat(column(dataSource, request.id(), "status")).isEqualTo("EXPIRED");
            assertThat(orders.seen).containsExactly("EXPIRED ORD1, committed: EXPIRED");
            razorpay.verify(1, postRequestedFor(urlPathEqualTo(QR_CODES + "/" + QR_ID + "/close")));
        });
    }

    @Test
    void theExpiryJobAsksRazorpayOneLastTimeSoAMissedWebhookIsNotLost() {
        withApp((context, mvc) -> {
            PaymentRequest request = checkout(context, Duration.ofMinutes(30));
            razorpay.stubFor(get(urlPathEqualTo(QR_CODES + "/" + QR_ID + "/payments"))
                    .willReturn(okJson(TestSupport.qrPayments("pay_Missed01", 49900))));
            clock.advance(Duration.ofMinutes(35).plusSeconds(1));
            context.getBean(QrIvoPaymentScheduler.class).expireAndRedeliver();

            PaymentRequest stored = context.getBean(PaymentStore.class).findById(request.id()).orElseThrow();
            assertThat(stored.status()).isEqualTo(PaymentStatus.NEEDS_REVIEW)
                    .as("found after the expiry time, so a person checks it, but it is not lost");
            assertThat(stored.reviews()).singleElement().satisfies(r -> assertThat(r.externalId()).isEqualTo("pay_Missed01"));
        });
    }

    @Test
    void pollingFindsAPaymentWhoseWebhookWasMissed() {
        withApp((context, mvc) -> {
            PaymentRequest request = checkout(context, Duration.ofMinutes(30));
            context.getBean(QrIvoPaymentScheduler.class).pollGateway();
            assertThat(column(dataSource, request.id(), "status")).isEqualTo("PENDING");

            razorpay.stubFor(get(urlPathEqualTo(QR_CODES + "/" + QR_ID + "/payments"))
                    .willReturn(okJson(TestSupport.qrPayments("pay_Missed02", 49900))));
            clock.advance(Duration.ofMinutes(10));
            context.getBean(QrIvoPaymentScheduler.class).pollGateway();

            PaymentRequest stored = context.getBean(PaymentStore.class).findById(request.id()).orElseThrow();
            assertThat(stored.status()).isEqualTo(PaymentStatus.PAID);
            assertThat(stored.confirmation().source()).isEqualTo(PaymentSource.GATEWAY_API);
            assertThat(orders.seen).containsExactly("PAID ORD1, committed: PAID");
        });
    }

    @Test
    void aFailingGatewayDoesNotStopTheOtherJobs() {
        withApp((context, mvc) -> {
            PaymentRequest request = checkout(context, Duration.ofMinutes(30));
            razorpay.stubFor(get(urlPathEqualTo(QR_CODES + "/" + QR_ID + "/payments"))
                    .willReturn(com.github.tomakehurst.wiremock.client.WireMock.serverError()));
            clock.advance(Duration.ofMinutes(35).plusSeconds(1));
            context.getBean(QrIvoPaymentScheduler.class).expireAndRedeliver();
            assertThat(column(dataSource, request.id(), "status")).isEqualTo("EXPIRED");
        });
    }
}
