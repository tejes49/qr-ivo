package io.github.tejes49.qrivo.sample;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import io.github.tejes49.qrivo.payments.PaymentRequest;
import io.github.tejes49.qrivo.payments.PaymentSource;
import io.github.tejes49.qrivo.payments.PaymentStatus;
import io.github.tejes49.qrivo.payments.PaymentStore;
import io.github.tejes49.qrivo.spring.payments.QrIvoPaymentPaidEvent;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.context.event.EventListener;
import org.springframework.core.env.Environment;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.context.ActiveProfiles;

/** The demo checkout with the simulator, over real HTTP. Every key and secret is fake. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "qr-ivo.payee-vpa=demo@upi", "qr-ivo.payee-name=qr-ivo Demo",
        "RAZORPAY_KEY_ID=rzp_test_FakeKeyForTests", "RAZORPAY_KEY_SECRET=fake-key-secret-1",
        "RAZORPAY_WEBHOOK_SECRET=fake-webhook-secret-1", "sample.webhook-simulator.enabled=true",
        "qr-ivo.razorpay.base-url=http://127.0.0.1:1"})      // nothing listens there: Razorpay is never called
@ActiveProfiles({"checkout", "dev"})
@Import(CheckoutTest.PaidEvents.class)
class CheckoutTest {

    static class PaidEvents {
        final AtomicInteger count = new AtomicInteger();

        @EventListener
        void paid(QrIvoPaymentPaidEvent event) {
            count.incrementAndGet();
        }
    }

    record Placed(String orderId, String paymentId) {
    }

    @Autowired
    Environment env;

    @Autowired
    PaymentStore store;

    @Autowired
    DemoShop shop;

    @Autowired
    PaidEvents events;

    @Autowired
    WebhookSimulator simulator;

    private final HttpClient http = HttpClient.newHttpClient();

    private HttpResponse<String> call(String method, String path) throws IOException, InterruptedException {
        URI uri = URI.create("http://127.0.0.1:" + env.getProperty("local.server.port") + path);
        return http.send(HttpRequest.newBuilder(uri).method(method, HttpRequest.BodyPublishers.noBody()).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private Placed placeOrder() throws Exception {
        HttpResponse<String> response = call("POST", "/checkout/orders");
        assertThat(response.statusCode()).isEqualTo(200);
        return new Placed(JsonPath.read(response.body(), "$.orderId"), JsonPath.read(response.body(), "$.paymentId"));
    }

    private String simulate(Placed order, String scenario) throws Exception {
        HttpResponse<String> response =
                call("POST", "/dev/simulate-webhook/" + order.paymentId() + "?scenario=" + scenario);
        assertThat(response.statusCode()).isEqualTo(200);
        return response.body();
    }

    private void expectStatus(Placed order, String status) throws Exception {
        assertThat(call("GET", "/qr-ivo/payments/" + order.paymentId() + "/status").body())
                .isEqualTo("{\"status\":\"" + status + "\"}");
    }

    private PaymentRequest stored(Placed order) {
        return store.findById(order.paymentId()).orElseThrow();
    }

    @Test
    void theHomePageIsTheCheckoutAndShowsTheServersCart() throws Exception {
        HttpResponse<String> home = call("GET", "/");
        assertThat(home.statusCode()).isEqualTo(302);
        assertThat(home.headers().firstValue("Location").orElseThrow()).endsWith("/checkout.html");
        assertThat(call("GET", "/checkout.html").body()).contains("BuildKart");

        String cart = call("GET", "/checkout/cart").body();
        assertThat((String) JsonPath.read(cart, "$.items[0].name")).isEqualTo("Cement bag, 50 kg");
        assertThat((Integer) JsonPath.read(cart, "$.items[0].quantity")).isEqualTo(2);
        assertThat((String) JsonPath.read(cart, "$.total")).isEqualTo("1.00");
        assertThat((Boolean) JsonPath.read(cart, "$.simulator")).isTrue();
    }

    @Test
    void theBrowserCannotChooseThePrice() throws Exception {
        HttpResponse<String> response = call("POST", "/checkout/orders?amount=0.01&total=0.01");
        String id = JsonPath.read(response.body(), "$.paymentId");
        assertThat(store.findById(id).orElseThrow().amount()).isEqualByComparingTo("1.00");
    }

    @Test
    void theRightAmountMarksTheOrderPaid() throws Exception {
        Placed order = placeOrder();
        expectStatus(order, "PENDING");
        assertThat(shop.status(order.orderId())).isEqualTo(DemoShop.OrderStatus.WAITING_FOR_PAYMENT);

        assertThat(simulate(order, "PAID")).contains("\"httpStatus\":200").contains("RECORDED");

        expectStatus(order, "PAID");
        assertThat(shop.status(order.orderId())).isEqualTo(DemoShop.OrderStatus.PAID);
        assertThat(stored(order).confirmation().source()).isEqualTo(PaymentSource.GATEWAY_WEBHOOK);
    }

    @Test
    void theSameWebhookTwicePaysOnce() throws Exception {
        Placed order = placeOrder();
        int before = events.count.get();
        simulate(order, "PAID");
        PaymentRequest paid = stored(order);
        assertThat(simulate(order, "PAID")).contains("\"httpStatus\":200");

        assertThat(stored(order)).isEqualTo(paid);
        assertThat(paid.reviews()).isEmpty();
        assertThat(events.count.get() - before).isEqualTo(1);
    }

    @Test
    void aWrongAmountNeedsReview() throws Exception {
        Placed order = placeOrder();
        assertThat(simulate(order, "WRONG_AMOUNT")).contains("\"httpStatus\":200");

        expectStatus(order, "NEEDS_REVIEW");
        assertThat(shop.status(order.orderId())).isEqualTo(DemoShop.OrderStatus.CHECK_PAYMENT);
        assertThat(stored(order).reviews()).hasSize(1);
    }

    @Test
    void aWrongSignatureChangesNothing() throws Exception {
        Placed order = placeOrder();
        PaymentRequest before = stored(order);
        assertThat(simulate(order, "WRONG_SIGNATURE")).contains("\"httpStatus\":400");

        assertThat(stored(order)).isEqualTo(before);
        assertThat(before.status()).isEqualTo(PaymentStatus.PENDING);
        assertThat(shop.status(order.orderId())).isEqualTo(DemoShop.OrderStatus.WAITING_FOR_PAYMENT);
    }

    @Test
    void theSimulatorOnlyAnswersThisComputer() throws Exception {
        Placed order = placeOrder();
        assertThat(simulateFrom("192.168.1.20", "192.168.1.10", order)).isEqualTo(403);      // a phone on the Wi-Fi
        assertThat(simulateFrom("127.0.0.1", "abc.share.zrok.io", order)).isEqualTo(403);    // through a tunnel
        expectStatus(order, "PENDING");
        assertThat(call("POST", "/dev/simulate-webhook/unknown").statusCode()).isEqualTo(404);
        assertThat(call("POST", "/dev/simulate-webhook/" + order.paymentId() + "?scenario=x").statusCode())
                .isEqualTo(400);
        assertThat(simulateFrom("127.0.0.1", "localhost", order)).isEqualTo(200);
    }

    private int simulateFrom(String remoteAddress, String host, Placed order) throws Exception {
        MockHttpServletRequest caller = new MockHttpServletRequest();
        caller.setRemoteAddr(remoteAddress);
        caller.setServerName(host);
        return simulator.simulate(order.paymentId(), WebhookSimulator.Scenario.PAID, caller).getStatusCode().value();
    }
}
