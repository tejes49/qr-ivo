package io.github.tejes49.qrivo.sample;

import io.github.tejes49.qrivo.payments.PaymentRequest;
import io.github.tejes49.qrivo.payments.PaymentStore;
import io.github.tejes49.qrivo.spring.QrIvoProperties;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Optional;
import java.util.Set;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * <b>Development only.</b> Plays Razorpay: sends a signed {@code qr_code.credited} webhook to this app's own
 * webhook endpoint, over real HTTP, so an order can be paid without Razorpay, a phone or money.
 *
 * <p>Off by default. It exists only with the profile {@code dev} <b>and</b>
 * {@code sample.webhook-simulator.enabled=true}; {@link WebhookSimulatorGuard} stops the app if that happens
 * in production or with live keys. It takes no target address and only calls {@code 127.0.0.1}, and it only
 * answers requests from this computer. Never copy it into a real app: it makes unpaid orders look paid.
 */
@RestController
@Profile(WebhookSimulator.DEV)
@ConditionalOnProperty(name = WebhookSimulator.ENABLED, havingValue = "true")
class WebhookSimulator {

    static final String ENABLED = "sample.webhook-simulator.enabled";
    static final String DEV = "dev";

    /** What Razorpay reports. */
    enum Scenario {

        /** The right amount. Sending it again repeats the same payment. */
        PAID,

        /** One rupee too much. */
        WRONG_AMOUNT,

        /** The right amount, signed with another secret. */
        WRONG_SIGNATURE
    }

    /** What the app's webhook endpoint answered. */
    record Sent(int httpStatus, String answer) {
    }

    private static final Logger log = LoggerFactory.getLogger(WebhookSimulator.class);
    private static final Set<String> LOCAL_NAMES = Set.of("localhost", "127.0.0.1", "[::1]", "::1");

    private final PaymentStore store;
    private final QrIvoProperties properties;
    private final Environment env;
    private final HttpClient http = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY)
            .connectTimeout(Duration.ofSeconds(5)).build();

    /** Takes the guard first, so its message is the one you see. */
    WebhookSimulator(WebhookSimulatorGuard guard, PaymentStore store, QrIvoProperties properties, Environment env) {
        this.store = store;
        this.properties = properties;
        this.env = env;
        log.warn("The Razorpay webhook SIMULATOR is on: orders can be marked as paid without money");
    }

    @PostMapping("/dev/simulate-webhook/{paymentId}")
    ResponseEntity<Sent> simulate(@PathVariable("paymentId") String paymentId,
                                  @RequestParam(name = "scenario", defaultValue = "PAID") Scenario scenario,
                                  HttpServletRequest caller) throws IOException, InterruptedException {
        if (!isFromThisComputer(caller)) {
            return ResponseEntity.status(403).build();
        }
        Optional<PaymentRequest> request = store.findById(paymentId);
        if (request.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(send(request.get(), scenario));
    }

    /** The host name check also stops requests that come in through a tunnel, which connects locally. */
    private static boolean isFromThisComputer(HttpServletRequest caller) {
        try {
            return InetAddress.getByName(caller.getRemoteAddr()).isLoopbackAddress()
                    && LOCAL_NAMES.contains(caller.getServerName());
        } catch (UnknownHostException e) {
            return false;
        }
    }

    private Sent send(PaymentRequest request, Scenario scenario) throws IOException, InterruptedException {
        BigDecimal amount = scenario == Scenario.WRONG_AMOUNT
                ? request.amount().add(BigDecimal.ONE) : request.amount();
        byte[] body = credited(request, amount, scenario).getBytes(StandardCharsets.UTF_8);
        String secret = properties.getRazorpay().getWebhookSecret();
        String signature = sign(body, scenario == Scenario.WRONG_SIGNATURE ? secret + "-wrong" : secret);

        URI uri = URI.create("http://127.0.0.1:" + env.getRequiredProperty("local.server.port")
                + properties.getWeb().getBasePath() + "/webhooks/razorpay");
        HttpResponse<String> response = http.send(HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .header("X-Razorpay-Signature", signature)
                .POST(HttpRequest.BodyPublishers.ofByteArray(body)).build(), HttpResponse.BodyHandlers.ofString());
        log.info("Simulated webhook {} for order {}: the app answered {}", scenario, request.orderId(),
                response.statusCode());
        return new Sent(response.statusCode(), response.body());
    }

    /** HMAC-SHA256 of the raw body in hex, as Razorpay documents it. */
    private static String sign(byte[] body, String secret) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(body));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Every Java runtime has HmacSHA256", e);
        }
    }

    /**
     * The fields of Razorpay's documented {@code qr_code.credited} sample that matter here. All values are
     * the app's own IDs and numbers, so none needs JSON escaping.
     *
     * @see <a href="https://razorpay.com/docs/webhooks/qr-codes">Razorpay: QR code webhooks</a>
     */
    private static String credited(PaymentRequest request, BigDecimal amount, Scenario scenario) {
        // Always the same for one order and scenario, so sending it again is a repeat, not a second payment.
        String paymentId = "pay_Sim" + scenario.ordinal() + request.reference();
        return """
                {
                  "entity": "event",
                  "account_id": "acc_Simulated",
                  "event": "qr_code.credited",
                  "contains": ["payment", "qr_code"],
                  "payload": {
                    "payment": {
                      "entity": {
                        "id": "%1$s",
                        "entity": "payment",
                        "amount": %2$d,
                        "currency": "INR",
                        "status": "captured",
                        "method": "upi",
                        "captured": true,
                        "notes": [],
                        "created_at": %5$d
                      }
                    },
                    "qr_code": {
                      "entity": {
                        "id": "qr_Sim%3$s",
                        "entity": "qr_code",
                        "usage": "single_use",
                        "type": "upi_qr",
                        "fixed_amount": true,
                        "status": "active",
                        "notes": {"qr_ivo_reference": "%3$s", "order_id": "%4$s"}
                      }
                    }
                  },
                  "created_at": %5$d
                }
                """.formatted(paymentId, amount.movePointRight(2).longValueExact(), request.reference(),
                request.orderId(), Instant.now().getEpochSecond());
    }
}
