package io.github.tejes49.qrivo.sample;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The test-mode check against a fake Razorpay on this computer. Every key is fake. */
class RazorpayTestModeCheckTest {

    private static final String KEY_ID = "rzp_test_FakeKeyForTests";
    private static final String KEY_SECRET = "fake-key-secret-1";
    private static final String QR = "/v1/payments/qr_codes/qr_FakeQrCode0001";

    private final List<String> calls = new CopyOnWriteArrayList<>();
    private HttpServer server;

    // How the fake Razorpay behaves
    private volatile JsonObject qr;
    private volatile String imageContent = "upi://pay?pa=private.id@icici&pn=Shop&tr=RZP1&am=1.00";
    private volatile int createStatus = 200;
    private volatile String createError = "";
    private volatile boolean testPaymentWorks;
    private volatile boolean paid;
    private volatile String fetchedAmount;
    private volatile boolean fetchFails;

    @BeforeEach
    void startFakeRazorpay() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", this::answer);
        server.start();
    }

    @AfterEach
    void stopFakeRazorpay() {
        server.stop(0);
    }

    private void answer(HttpExchange exchange) throws IOException {
        String call = exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath();
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        calls.add(call);
        switch (call) {
            case "POST /v1/payments/qr_codes" -> {
                if (createStatus != 200) {
                    reply(exchange, createStatus, error(createError));
                    return;
                }
                qr = JsonParser.parseString(body).getAsJsonObject();
                qr.addProperty("id", "qr_FakeQrCode0001");
                qr.addProperty("status", "active");
                qr.addProperty("image_url", "https://rzp.io/i/FakeImage");
                if (imageContent != null) {
                    qr.addProperty("image_content", imageContent);
                }
                reply(exchange, 200, qr.toString());
            }
            case "GET " + QR -> {
                if (fetchFails) {
                    reply(exchange, 500, error("Try later"));
                    return;
                }
                JsonObject copy = qr.deepCopy();
                if (fetchedAmount != null) {
                    copy.addProperty("payment_amount", fetchedAmount);
                }
                reply(exchange, 200, copy.toString());
            }
            case "POST " + QR + "/close" -> {
                qr.addProperty("status", "closed");
                qr.addProperty("close_reason", "on_demand");
                reply(exchange, 200, qr.toString());
            }
            case "POST /v1/bharatqr/pay/test" -> {
                if (!testPaymentWorks) {
                    reply(exchange, 400, error("The id provided does not exist"));
                    return;
                }
                assertThat(JsonParser.parseString(body)).isEqualTo(JsonParser.parseString(
                        "{\"reference\":\"qr_FakeQrCode0001\",\"amount\":100,\"method\":\"upi\"}"));
                paid = true;
                qr.addProperty("status", "closed");
                reply(exchange, 200, "{\"id\":\"pay_Fake0001\"}");
            }
            case "GET " + QR + "/payments" -> reply(exchange, 200, "{\"items\":[" + (paid
                    ? "{\"id\":\"pay_Fake0001\",\"amount\":100,\"currency\":\"INR\",\"status\":\"captured\"}" : "")
                    + "]}");
            default -> reply(exchange, 404, error("Unknown call"));
        }
    }

    private static String error(String description) {
        return "{\"error\":{\"code\":\"BAD_REQUEST_ERROR\",\"description\":\"" + description + "\"}}";
    }

    private static void reply(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private record Outcome(int exitCode, String output) {
    }

    private Outcome run(Map<String, String> env, String... args) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        int code = new RazorpayTestModeCheck("http://127.0.0.1:" + server.getAddress().getPort(),
                Duration.ofMillis(1), new PrintStream(bytes, true, StandardCharsets.UTF_8)).check(args, env);
        String output = bytes.toString(StandardCharsets.UTF_8);
        assertThat(output).doesNotContain("FakeKeyForTests").doesNotContain(KEY_SECRET)
                .doesNotContain("Basic ").doesNotContain("private.id");
        return new Outcome(code, output);
    }

    private Outcome run(String... args) {
        return run(Map.of("RAZORPAY_KEY_ID", KEY_ID, "RAZORPAY_KEY_SECRET", KEY_SECRET), args);
    }

    @Test
    void createsFetchesAndCloses() {
        Outcome outcome = run("razorpay-check");
        assertThat(outcome.output()).contains("OK    payment_amount is 100", "OK    usage is single_use",
                "OK    notes.qr_ivo_reference is", "image_content is there, a upi:// link with the params pa, pn, tr, am",
                "OK    status is closed", "RESULT: OK").doesNotContain("FAIL");
        assertThat(outcome.exitCode()).isZero();
        assertThat(calls).containsSubsequence("POST /v1/payments/qr_codes", "GET " + QR, "POST " + QR + "/close",
                "GET " + QR).doesNotContain("POST /v1/bharatqr/pay/test");
    }

    @Test
    void withoutImageContentItExplainsButDoesNotFail() {
        imageContent = null;
        Outcome outcome = run("razorpay-check");
        assertThat(outcome.output()).contains("no image_content", "qr_image_content");
        assertThat(outcome.exitCode()).isZero();
    }

    @Test
    void anUnexpectedFieldIsReportedAndTheQrCodeIsStillClosed() {
        fetchedAmount = "1";
        Outcome outcome = run("razorpay-check");
        assertThat(outcome.output()).contains("FAIL  payment_amount is 1; expected 100", "RESULT: 1 problem");
        assertThat(outcome.exitCode()).isEqualTo(1);
        assertThat(calls).contains("POST " + QR + "/close");
    }

    @Test
    void theQrCodeIsClosedEvenIfFetchingFails() {
        fetchFails = true;
        assertThat(run("razorpay-check").exitCode()).isEqualTo(1);
        assertThat(calls).contains("POST " + QR + "/close");
    }

    @Test
    void aTestPaymentThatWorksMarksTheRequestPaid() {
        testPaymentWorks = true;
        Outcome outcome = run("razorpay-check", "--try-test-payment");
        assertThat(outcome.output()).contains("marked the request PAID", "already closed by Razorpay", "RESULT: OK");
        assertThat(outcome.exitCode()).isZero();
    }

    @Test
    void aRefusedTestPaymentIsNotAFailure() {
        Outcome outcome = run("razorpay-check", "--try-test-payment");
        assertThat(outcome.output()).contains("not possible for this QR code", "The id provided does not exist",
                "OK    status is closed").doesNotContain("FAIL");
        assertThat(outcome.exitCode()).isZero();
    }

    @Test
    void wrongKeysAndMissingActivationAreExplained() {
        createStatus = 401;
        createError = "Bad key " + KEY_ID + " with " + KEY_SECRET;      // even if Razorpay repeats them
        assertThat(run("razorpay-check").output()).contains("Bad key [hidden] with [hidden]", "secret is wrong");
        createStatus = 400;
        createError = "The requested URL was not found on the server.";
        Outcome outcome = run("razorpay-check");
        assertThat(outcome.output()).contains("probably not activated");
        assertThat(outcome.exitCode()).isEqualTo(1);
    }

    @Test
    void withoutTestKeysNothingIsSent() {
        assertThat(run(Map.of(), "razorpay-check").exitCode()).isEqualTo(2);
        assertThat(run(Map.of("RAZORPAY_KEY_ID", KEY_ID), "razorpay-check").exitCode()).isEqualTo(2);
        assertThat(run(Map.of("RAZORPAY_KEY_ID", "rzp_live_FakeKeyForTests", "RAZORPAY_KEY_SECRET", KEY_SECRET),
                "razorpay-check").output()).contains("only runs with test keys");
        assertThat(run("razorpay-check", "--what").exitCode()).isEqualTo(2);
        assertThat(calls).isEmpty();
    }
}
