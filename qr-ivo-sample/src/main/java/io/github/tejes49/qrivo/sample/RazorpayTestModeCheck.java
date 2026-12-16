package io.github.tejes49.qrivo.sample;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import io.github.tejes49.qrivo.core.Payee;
import io.github.tejes49.qrivo.core.QrIvoException;
import io.github.tejes49.qrivo.payments.GatewayQr;
import io.github.tejes49.qrivo.payments.InMemoryPaymentStore;
import io.github.tejes49.qrivo.payments.PaymentRequest;
import io.github.tejes49.qrivo.payments.PaymentService;
import io.github.tejes49.qrivo.payments.PaymentStatus;
import io.github.tejes49.qrivo.razorpay.RazorpayClient;
import io.github.tejes49.qrivo.razorpay.RazorpayException;
import io.github.tejes49.qrivo.razorpay.RazorpayGateway;
import java.io.IOException;
import java.io.PrintStream;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Checks qr-ivo against Razorpay's real API in <b>test mode</b>: makes a single-use ₹1 QR code through
 * qr-ivo, fetches it, closes it, and compares every field that qr-ivo relies on. No money moves.
 *
 * <p>Run it with {@code java -jar qr-ivo-sample-....jar razorpay-check}. The keys come only from the
 * environment variables {@code RAZORPAY_KEY_ID} and {@code RAZORPAY_KEY_SECRET}. A key that isn't a test
 * key is refused before any call, and neither value is ever printed. With {@code --try-test-payment} it also
 * tries Razorpay's BharatQR test-payment route, which isn't documented for these QR codes.
 *
 * <p>Fetching the QR code and the test payment are plain HTTP calls here, not part of the library.
 */
final class RazorpayTestModeCheck {

    /** The first argument that starts this check instead of the demo app. */
    static final String COMMAND = "razorpay-check";
    static final String TRY_TEST_PAYMENT = "--try-test-payment";

    private static final BigDecimal AMOUNT = new BigDecimal("1.00");
    private static final int PAISE = 100;

    private final String baseUrl;
    private final Duration pollDelay;
    private final PrintStream out;
    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(10)).build();    // never follows redirects

    private List<String> secrets = List.of();
    private String authorization;
    private int problems;

    RazorpayTestModeCheck(String baseUrl, Duration pollDelay, PrintStream out) {
        this.baseUrl = baseUrl;
        this.pollDelay = pollDelay;
        this.out = out;
    }

    /** Runs the check against the real API. */
    static int run(String[] args, Map<String, String> env) {
        return new RazorpayTestModeCheck(RazorpayClient.DEFAULT_BASE_URL, Duration.ofSeconds(2), System.out)
                .check(args, env);
    }

    /**
     * Runs every step.
     *
     * @return 0 if qr-ivo works with this account, 1 if something is wrong, 2 if it could not start
     */
    int check(String[] args, Map<String, String> env) {
        List<String> options = Arrays.asList(args).subList(1, args.length);
        for (String option : options) {
            if (!option.equals(TRY_TEST_PAYMENT)) {
                say("Unknown option; the only one is " + TRY_TEST_PAYMENT);
                return 2;
            }
        }
        String keyId = env.getOrDefault("RAZORPAY_KEY_ID", "").strip();
        String keySecret = env.getOrDefault("RAZORPAY_KEY_SECRET", "").strip();
        if (keyId.isEmpty() || keySecret.isEmpty()) {
            say("Set the environment variables RAZORPAY_KEY_ID and RAZORPAY_KEY_SECRET first.");
            return 2;
        }
        if (!keyId.startsWith("rzp_test_")) {
            say("RAZORPAY_KEY_ID does not start with rzp_test_. This check only runs with test keys; nothing was sent.");
            return 2;
        }
        String basic = Base64.getEncoder().encodeToString(
                (keyId + ":" + keySecret).getBytes(StandardCharsets.UTF_8));
        secrets = List.of(basic, keySecret, keyId);
        authorization = "Basic " + basic;

        say("Razorpay test-mode check. No money moves. Keys: from the environment, not shown.");
        InMemoryPaymentStore store = new InMemoryPaymentStore();
        // Razorpay pays your Razorpay account, so this UPI ID is never used.
        Payee payee = Payee.builder("default").vpa("demo@upi").name("qr-ivo test").build();
        PaymentService payments = PaymentService.builder(store, id -> Optional.of(payee))
                .expiry(Duration.ofMinutes(35)).build();
        RazorpayGateway gateway;
        try {
            gateway = new RazorpayGateway(RazorpayClient.builder(keyId, keySecret).baseUrl(baseUrl).build(), payments);
        } catch (QrIvoException e) {
            say("The keys can't be used: " + e.getMessage());
            return 2;
        }

        PaymentRequest request;
        step("1. Create a single-use QR code for INR 1.00 through qr-ivo");
        try {
            request = gateway.createQr(payments.create("CHECK-1", AMOUNT, "default", "qr-ivo check").request());
        } catch (RazorpayException e) {
            fail("Razorpay did not make a QR code: " + e.getMessage());
            explain(e);
            return finish();
        }
        ok("created " + request.gatewayQr().id() + ", closes at " + request.gatewayQr().closesAt());

        boolean closed = false;
        try {
            step("2. Fetch it from Razorpay and compare");
            compare(fetch(request.gatewayQr().id()), request);
            if (options.contains(TRY_TEST_PAYMENT)) {
                step("3. Try a test payment (experiment: documented for BharatQR codes only)");
                tryTestPayment(gateway, request);
            } else {
                step("3. Test payment: skipped. Add " + TRY_TEST_PAYMENT + " to try it");
            }
        } catch (RazorpayException e) {
            fail(e.getMessage());
        } finally {
            closed = close(gateway, request);
        }
        if (!closed) {
            say("   The QR code may still be open. It closes by itself at " + request.gatewayQr().closesAt() + ".");
        }
        return finish();
    }

    private void compare(JsonObject qr, PaymentRequest request) {
        say("   fields Razorpay sent: " + String.join(", ", qr.keySet()));
        expect("type", "upi_qr", text(qr, "type"));
        expect("usage", "single_use", text(qr, "usage"));
        expect("fixed_amount", "true", text(qr, "fixed_amount"));
        expect("payment_amount", String.valueOf(PAISE), text(qr, "payment_amount"));
        expect("status", "active", text(qr, "status"));
        GatewayQr created = request.gatewayQr();
        expect("close_by", String.valueOf(created.closesAt().getEpochSecond()), text(qr, "close_by"));
        long minutes = Duration.between(Instant.now(), created.closesAt()).toSeconds() / 60;
        if (minutes < 28 || minutes > 30) {
            fail("close_by is " + minutes + " minutes from now; qr-ivo asked for 30. Is this computer's clock right?");
        }
        JsonElement notes = qr.get("notes");
        expect("notes.qr_ivo_reference", request.reference(),
                notes != null && notes.isJsonObject() ? text(notes.getAsJsonObject(), "qr_ivo_reference") : null);

        // Only names are printed: the link contains your Razorpay UPI ID.
        if (text(qr, "image_url") != null) {
            ok("image_url is there");
        } else {
            say("   INFO  no image_url");
        }
        String content = created.content();
        if (content == null) {
            say("   INFO  no image_content: qr-ivo will redirect to Razorpay's image. To let qr-ivo draw the QR code,");
            say("         ask Razorpay support to turn on qr_image_content.");
        } else {
            ok("image_content is there, a upi:// link with the params " + paramNames(content));
        }
    }

    private void tryTestPayment(RazorpayGateway gateway, PaymentRequest request) {
        JsonObject body = new JsonObject();
        body.addProperty("reference", request.gatewayQr().id());
        body.addProperty("amount", PAISE);
        body.addProperty("method", "upi");
        try {
            JsonObject answer = send("POST", "/v1/bharatqr/pay/test", body.toString());
            say("   INFO  Razorpay accepted the call; fields it sent: " + String.join(", ", answer.keySet()));
        } catch (RazorpayException e) {
            say("   INFO  not possible for this QR code: " + e.getMessage());
            say("         Not a problem with qr-ivo. Payments can then only be tested in live mode (layer 3).");
            return;
        }
        PaymentRequest result = request;
        for (int attempt = 0; attempt < 5 && result.status() == PaymentStatus.PENDING; attempt++) {
            pause();
            result = gateway.checkPayments(result);
        }
        if (result.status() == PaymentStatus.PAID) {
            ok("the test payment arrived, and qr-ivo marked the request PAID");
        } else if (result.status() == PaymentStatus.PENDING) {
            say("   INFO  Razorpay lists no received payment for the QR code, so this route doesn't help here");
        } else {
            fail("the payment arrived, but the request is " + result.status());
        }
    }

    /** Always runs once a QR code exists, so none is left open. */
    private boolean close(RazorpayGateway gateway, PaymentRequest request) {
        step("4. Close it through qr-ivo and check");
        try {
            String id = request.gatewayQr().id();
            if ("closed".equals(text(fetchQuietly(id), "status"))) {
                ok("already closed by Razorpay");       // a single-use code closes when it is paid
                return true;
            }
            gateway.closeQr(request);
            JsonObject qr = fetch(id);
            expect("status", "closed", text(qr, "status"));
            say("   INFO  close_reason is " + text(qr, "close_reason"));
            return "closed".equals(text(qr, "status"));
        } catch (RazorpayException e) {
            fail(e.getMessage());
            return false;
        }
    }

    private void explain(RazorpayException e) {
        if (e.getStatusCode() == 401) {
            say("   The key ID or secret is wrong, or they don't belong together. Check both in Razorpay's dashboard,");
            say("   in Test Mode, under API Keys.");
        } else if (e.getStatusCode() == 400 || e.getStatusCode() == 403 || e.getStatusCode() == 404) {
            say("   If the keys are right, QR Codes are probably not activated for your account: Razorpay calls upi_qr an");
            say("   on-demand feature. Ask their support to turn it on, for test mode too.");
        } else if (e.getStatusCode() == 0) {
            say("   Check your internet connection, proxy or firewall.");
        }
    }

    private int finish() {
        say("");
        say(problems == 0 ? "RESULT: OK. qr-ivo and Razorpay's test API agree."
                : "RESULT: " + problems + (problems == 1 ? " problem" : " problems") + ", see FAIL above.");
        return problems == 0 ? 0 : 1;
    }

    private JsonObject fetch(String qrId) {
        return send("GET", "/v1/payments/qr_codes/" + qrId, null);
    }

    /** Closing must be tried even if this fails. */
    private JsonObject fetchQuietly(String qrId) {
        try {
            return fetch(qrId);
        } catch (RazorpayException e) {
            return new JsonObject();
        }
    }

    private JsonObject send(String method, String path, String body) {
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + path)).timeout(Duration.ofSeconds(20))
                .header("Authorization", authorization).header("Accept", "application/json")
                .header("Content-Type", "application/json")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(body)).build();
        try {
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            JsonObject json = json(response.body());
            if (response.statusCode() / 100 != 2) {
                JsonElement error = json.get("error");
                JsonObject details = error != null && error.isJsonObject() ? error.getAsJsonObject() : new JsonObject();
                throw new RazorpayException(response.statusCode(), text(details, "code"), text(details, "description"));
            }
            return json;
        } catch (IOException e) {
            throw new RazorpayException("Can't reach Razorpay: " + e.getClass().getSimpleName(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RazorpayException("Interrupted", e);
        }
    }

    private static JsonObject json(String body) {
        try {
            JsonElement parsed = JsonParser.parseString(body);
            return parsed.isJsonObject() ? parsed.getAsJsonObject() : new JsonObject();
        } catch (JsonParseException e) {
            return new JsonObject();        // e.g. an HTML error page; the status says enough
        }
    }

    private static String text(JsonObject object, String name) {
        JsonElement value = object.get(name);
        return value != null && value.isJsonPrimitive() ? value.getAsString() : null;
    }

    private static String paramNames(String link) {
        String query = link.substring(link.indexOf('?') + 1);
        return String.join(", ", Arrays.stream(query.split("&")).map(p -> p.split("=", 2)[0]).toList());
    }

    private void pause() {
        try {
            Thread.sleep(pollDelay.toMillis());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RazorpayException("Interrupted", e);
        }
    }

    private void expect(String field, String expected, String actual) {
        if (expected.equals(actual)) {
            ok(field + " is " + actual);
        } else {
            fail(field + " is " + actual + "; expected " + expected);
        }
    }

    private void step(String title) {
        say("");
        say(title);
    }

    private void ok(String message) {
        say("   OK    " + message);
    }

    private void fail(String message) {
        problems++;
        say("   FAIL  " + message);
    }

    /** The only place that prints, so a key or secret can't slip through, not even in Razorpay's own text. */
    private void say(String line) {
        String safe = line;
        for (String secret : secrets) {
            safe = safe.replace(secret, "[hidden]");
        }
        out.println(safe);
    }
}
