package io.github.tejes49.qrivo.razorpay;

import com.google.gson.JsonObject;
import io.github.tejes49.qrivo.payments.PaymentService;
import io.github.tejes49.qrivo.payments.PaymentSource;
import io.github.tejes49.qrivo.payments.PaymentStore;

import java.nio.charset.StandardCharsets;
import java.util.Objects;

/**
 * Turns Razorpay's {@code qr_code.credited} webhook into a paid request. Thread-safe.
 *
 * <p>Answer {@link Result#REJECTED} with status 400 and the other results with 200. If {@link #handle}
 * throws, answer with 500: Razorpay then sends the webhook again. Answer within 5 seconds, or Razorpay
 * counts it as failed. It turns a webhook off after 24 hours of failures.
 *
 * @see <a href="https://razorpay.com/docs/webhooks/qr-codes">Razorpay: QR code webhooks</a>
 * @see <a href="https://razorpay.com/docs/webhooks/best-practices">Razorpay: retries</a>
 */
public final class RazorpayWebhookHandler {

    /** What happened to a webhook. */
    public enum Result {

        /** The signature is missing or wrong. Nothing was read or changed. */
        REJECTED,

        /** A real webhook that is not about a payment of this app. Nothing was changed. */
        IGNORED,

        /** The payment was recorded, now or before. The request can be {@code PAID} or need review. */
        RECORDED
    }

    private static final System.Logger LOG = System.getLogger(RazorpayWebhookHandler.class.getName());

    private final RazorpayWebhookVerifier verifier;
    private final PaymentStore store;
    private final PaymentService payments;

    /**
     * Creates a handler.
     *
     * @param verifier checks the signature
     * @param store    the store that {@code payments} uses
     * @param payments records the payment
     */
    public RazorpayWebhookHandler(RazorpayWebhookVerifier verifier, PaymentStore store, PaymentService payments) {
        this.verifier = Objects.requireNonNull(verifier, "verifier");
        this.store = Objects.requireNonNull(store, "store");
        this.payments = Objects.requireNonNull(payments, "payments");
    }

    /**
     * Checks and handles one webhook. Handling the same one again is harmless.
     *
     * @param rawBody   the request body exactly as received, as bytes
     * @param signature the {@link RazorpayWebhookVerifier#SIGNATURE_HEADER} header, or {@code null}
     * @return what happened
     * @throws RazorpayException if a signed webhook can't be understood
     */
    public Result handle(byte[] rawBody, String signature) {
        if (!verifier.isValid(rawBody, signature)) {
            return Result.REJECTED;
        }
        JsonObject event = Json.parse(new String(rawBody, StandardCharsets.UTF_8));
        if (!"qr_code.credited".equals(Json.text(event, "event"))) {
            return Result.IGNORED;
        }
        JsonObject payload = Json.object(event, "payload");
        JsonObject qr = Json.object(Json.object(payload, "qr_code"), "entity");
        String reference = Json.text(Json.object(qr, "notes"), RazorpayGateway.REFERENCE_NOTE);
        if (reference == null) {
            return Result.IGNORED;      // a QR code made elsewhere, e.g. in the dashboard
        }
        RazorpayPayment payment = Json.payment(Json.object(Json.object(payload, "payment"), "entity"));
        if (store.findByReference(reference).isEmpty()) {
            // Not an error: repeating it would not help, and would get the webhook turned off.
            LOG.log(System.Logger.Level.WARNING, "Razorpay reported payment " + payment.id()
                    + " for a reference that is not in the payment store; check it in Razorpay's dashboard");
            return Result.IGNORED;
        }
        if (!payment.isReceived()) {
            LOG.log(System.Logger.Level.WARNING, "Ignored Razorpay payment " + payment.id()
                    + ": it is not a captured payment in INR");
            return Result.IGNORED;
        }
        payments.markPaid(reference, payment.amount(), PaymentSource.GATEWAY_WEBHOOK, payment.id());
        return Result.RECORDED;
    }
}
