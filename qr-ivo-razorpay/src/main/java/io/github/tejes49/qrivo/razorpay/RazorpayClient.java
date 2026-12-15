package io.github.tejes49.qrivo.razorpay;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.tejes49.qrivo.core.QrIvoException;
import io.github.tejes49.qrivo.payments.GatewayQr;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;

/**
 * Calls Razorpay's QR Codes API. Thread-safe; create one and keep it. Most apps use it through
 * {@link RazorpayGateway}.
 *
 * <p>Reading calls are tried up to 3 times if Razorpay can't be reached, is overloaded or fails.
 * Creating and closing are never repeated, because the first try may have worked.
 *
 * @see <a href="https://razorpay.com/docs/api/qr-codes/">Razorpay's QR Codes API</a>
 */
public final class RazorpayClient {

    /** Razorpay's API. Test and live mode have the same address; the key decides. */
    public static final String DEFAULT_BASE_URL = "https://api.razorpay.com";

    /** Razorpay returns 10 payments unless asked for more; 100 is the most. */
    private static final int PAGE_SIZE = 100;

    private static final int READ_ATTEMPTS = 3;

    private static final Pattern QR_ID = Pattern.compile("^qr_[A-Za-z0-9]{1,50}$");
    private static final Pattern VISIBLE_ASCII = Pattern.compile("^[!-~]+$");

    private final HttpClient http;
    private final String qrCodesUrl;
    private final String authorization;
    private final Duration connectTimeout;
    private final Duration readTimeout;
    private final Duration retryDelay;

    private RazorpayClient(Builder b, String baseUrl) {
        this.qrCodesUrl = baseUrl + "/v1/payments/qr_codes";
        this.authorization = "Basic " + Base64.getEncoder().encodeToString(
                (b.keyId + ":" + b.keySecret).getBytes(StandardCharsets.UTF_8));
        this.connectTimeout = b.connectTimeout;
        this.readTimeout = b.readTimeout;
        this.retryDelay = b.retryDelay;
        // Never follows redirects, so the key is only ever sent to the configured address.
        this.http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .followRedirects(HttpClient.Redirect.NEVER).connectTimeout(connectTimeout).build();
    }

    /**
     * Starts building a client. Read both values from the environment or a secret store; never put
     * them in a file that you commit.
     *
     * @param keyId     the API key ID, e.g. {@code rzp_test_...}
     * @param keySecret the API key secret. This is not the webhook secret
     * @return a new builder
     */
    public static Builder builder(String keyId, String keySecret) {
        return new Builder(keyId, keySecret);
    }

    /**
     * Creates a QR code for one payment of exactly this amount.
     *
     * @param amount      amount in rupees
     * @param description what the payment is for
     * @param closeBy     when Razorpay stops accepting payments, 2 minutes to 2 hours from now
     * @param notes       up to 15 notes of up to 256 characters. They come back in the webhook
     * @return the QR code, with the closing time that Razorpay applied
     * @throws RazorpayException if Razorpay refuses or can't be reached. After a timeout the QR code may
     *                           exist without anyone seeing it, which is harmless
     */
    public GatewayQr createQr(BigDecimal amount, String description, Instant closeBy, Map<String, String> notes) {
        long paise = Paise.fromRupees(amount);
        JsonObject body = new JsonObject();
        body.addProperty("type", "upi_qr");
        body.addProperty("usage", "single_use");
        body.addProperty("fixed_amount", true);
        body.addProperty("payment_amount", paise);
        body.addProperty("description", description);
        body.addProperty("close_by", closeBy.getEpochSecond());
        JsonObject noteValues = new JsonObject();
        notes.forEach(noteValues::addProperty);
        body.add("notes", noteValues);

        JsonObject qr = send(request("").header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString())).build());
        Long returned = Json.number(qr, "payment_amount");
        if (returned == null || returned != paise) {
            throw new RazorpayException("Razorpay made a QR code for another amount: asked for " + paise
                    + " paise, got " + returned, null);
        }
        String id = Json.text(qr, "id");
        if (id == null || !QR_ID.matcher(id).matches()) {
            throw new RazorpayException("Razorpay sent a QR code without a valid id", null);
        }
        Long applied = Json.number(qr, "close_by");
        try {
            return new GatewayQr(id, Json.text(qr, "image_content"), Json.text(qr, "image_url"),
                    applied != null ? Instant.ofEpochSecond(applied) : closeBy);
        } catch (QrIvoException e) {
            throw new RazorpayException("Razorpay sent a QR code that can't be used", e);
        }
    }

    /**
     * Closes a QR code, so it can't be paid any more.
     *
     * @param qrId Razorpay's QR code ID
     * @throws RazorpayException if Razorpay refuses, e.g. because it doesn't know the QR code, or can't
     *                           be reached
     */
    public void closeQr(String qrId) {
        send(request("/" + checked(qrId) + "/close").POST(HttpRequest.BodyPublishers.noBody()).build());
    }

    /**
     * Returns the payments made with a QR code, newest first as Razorpay sends them. At most 100, which
     * is plenty for the single-use codes made by {@link #createQr}.
     *
     * @param qrId Razorpay's QR code ID
     * @return the payments, in any status
     * @throws RazorpayException if Razorpay refuses or can't be reached
     */
    public List<RazorpayPayment> fetchPayments(String qrId) {
        HttpRequest request = request("/" + checked(qrId) + "/payments?count=" + PAGE_SIZE).GET().build();
        JsonElement items = sendWithRetries(request).get("items");
        if (items == null || !items.isJsonArray()) {
            throw new RazorpayException("Razorpay sent a list of payments without items", null);
        }
        List<RazorpayPayment> payments = new ArrayList<>();
        JsonArray array = items.getAsJsonArray();
        for (JsonElement item : array) {
            payments.add(Json.payment(item.isJsonObject() ? item.getAsJsonObject() : null));
        }
        return List.copyOf(payments);
    }

    private static String checked(String qrId) {
        if (qrId == null || !QR_ID.matcher(qrId).matches()) {
            throw new QrIvoException("Invalid Razorpay QR code ID; expected e.g. qr_HMsVL8HOpbMcjU");
        }
        return qrId;
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create(qrCodesUrl + path)).timeout(readTimeout)
                .header("Authorization", authorization).header("Accept", "application/json");
    }

    private JsonObject sendWithRetries(HttpRequest request) {
        for (int attempt = 1; ; attempt++) {
            try {
                return send(request);
            } catch (RazorpayException e) {
                int status = e.getStatusCode();
                boolean temporary = status >= 500 || status == 429 || e.getCause() instanceof IOException;
                if (!temporary || attempt == READ_ATTEMPTS) {
                    throw e;
                }
                pause(retryDelay.multipliedBy(1L << (attempt - 1)));
            }
        }
    }

    private static void pause(Duration time) {
        try {
            Thread.sleep(time.toMillis());
        } catch (InterruptedException e) {
            throw interrupted(e);
        }
    }

    private JsonObject send(HttpRequest request) {
        // The request's own timeout ends when the headers arrive; this one also covers a slow body.
        CompletableFuture<HttpResponse<String>> pending =
                http.sendAsync(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        HttpResponse<String> response;
        try {
            response = pending.get(connectTimeout.plus(readTimeout).toMillis(), TimeUnit.MILLISECONDS);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            throw new RazorpayException("Can't reach Razorpay: " + cause.getClass().getSimpleName(), cause);
        } catch (TimeoutException e) {
            pending.cancel(true);
            throw new RazorpayException("Razorpay did not answer in time", new IOException("timeout", e));
        } catch (InterruptedException e) {
            pending.cancel(true);
            throw interrupted(e);
        }
        if (response.statusCode() / 100 != 2) {
            throw error(response);
        }
        return Json.parse(response.body());
    }

    private static RazorpayException interrupted(InterruptedException e) {
        Thread.currentThread().interrupt();
        return new RazorpayException("Interrupted while waiting for Razorpay", e);
    }

    private static RazorpayException error(HttpResponse<String> response) {
        JsonObject error = null;
        try {
            error = Json.object(Json.parse(response.body()), "error");
        } catch (RazorpayException notJson) {
            // e.g. an HTML page from a proxy; the status says enough
        }
        return new RazorpayException(response.statusCode(), Json.text(error, "code"),
                Json.text(error, "description"));
    }

    /** Builder for {@link RazorpayClient}. Not thread-safe. */
    public static final class Builder {

        private final String keyId;
        private final String keySecret;
        private String baseUrl = DEFAULT_BASE_URL;
        private Duration connectTimeout = Duration.ofSeconds(5);
        private Duration readTimeout = Duration.ofSeconds(10);
        private Duration retryDelay = Duration.ofMillis(500);

        private Builder(String keyId, String keySecret) {
            this.keyId = keyId;
            this.keySecret = keySecret;
        }

        /**
         * Sets another address, e.g. a fake server in tests. Default: {@link #DEFAULT_BASE_URL}.
         *
         * @param baseUrl an {@code https://} address, or {@code http://localhost}
         * @return this builder
         */
        public Builder baseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
            return this;
        }

        /**
         * Sets how long to wait for a connection. Default: 5 seconds.
         *
         * @param timeout the timeout
         * @return this builder
         */
        public Builder connectTimeout(Duration timeout) {
            this.connectTimeout = Objects.requireNonNull(timeout, "timeout");
            return this;
        }

        /**
         * Sets how long to wait for an answer. Default: 10 seconds.
         *
         * @param timeout the timeout
         * @return this builder
         */
        public Builder readTimeout(Duration timeout) {
            this.readTimeout = Objects.requireNonNull(timeout, "timeout");
            return this;
        }

        /** Wait before the second try of a reading call; doubled before the third. */
        Builder retryDelay(Duration delay) {
            this.retryDelay = delay;
            return this;
        }

        /**
         * Checks the settings and creates the client. Makes no network call, so a wrong key only shows
         * at the first use.
         *
         * @return the client
         * @throws QrIvoException listing every problem found, never the secret itself
         */
        public RazorpayClient build() {
            List<String> errors = new ArrayList<>();
            if (keyId == null || !VISIBLE_ASCII.matcher(keyId).matches() || keyId.contains(":")) {
                errors.add("Razorpay key ID must be set, without spaces, e.g. rzp_test_...");
            }
            if (keySecret == null || !VISIBLE_ASCII.matcher(keySecret).matches()) {
                errors.add("Razorpay key secret must be set, without spaces");
            }
            String url = baseUrl == null ? "" : baseUrl.replaceAll("/+$", "");
            if (!isSafe(url)) {
                errors.add("Razorpay base URL must be an https:// address");
            }
            if (connectTimeout.toMillis() < 1 || readTimeout.toMillis() < 1) {
                errors.add("Timeouts must be positive");
            }
            if (!errors.isEmpty()) {
                throw new QrIvoException("Invalid Razorpay settings", errors);
            }
            return new RazorpayClient(this, url);
        }

        private static boolean isSafe(String url) {
            try {
                URI uri = URI.create(url);
                String host = uri.getHost();
                return host != null && uri.getUserInfo() == null && ("https".equals(uri.getScheme())
                        || ("http".equals(uri.getScheme()) && (host.equals("localhost") || host.equals("127.0.0.1"))));
            } catch (IllegalArgumentException e) {
                return false;
            }
        }
    }
}
