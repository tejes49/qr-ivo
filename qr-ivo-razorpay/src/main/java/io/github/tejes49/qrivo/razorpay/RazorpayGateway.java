package io.github.tejes49.qrivo.razorpay;

import io.github.tejes49.qrivo.core.QrIvoException;
import io.github.tejes49.qrivo.core.QrOptions;
import io.github.tejes49.qrivo.core.UpiQrGenerator;
import io.github.tejes49.qrivo.payments.GatewayQr;
import io.github.tejes49.qrivo.payments.PaymentRequest;
import io.github.tejes49.qrivo.payments.PaymentService;
import io.github.tejes49.qrivo.payments.PaymentSource;
import io.github.tejes49.qrivo.payments.PaymentStatus;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Gives payment requests a Razorpay QR code: single use, fixed amount, paid to your Razorpay account.
 * Thread-safe.
 *
 * <pre>{@code
 * PaymentRequest request = payments.create("ORD1", amount, "shop").request();
 * GatewayQr qr = gateway.createQr(request).gatewayQr();
 * Optional<byte[]> png = RazorpayGateway.qrPng(qr, QrOptions.defaults());   // else show qr.imageUrl()
 * }</pre>
 *
 * <p><b>Show only this QR code, not the link from {@link PaymentService}.</b> That link pays the payee's
 * UPI ID directly, and Razorpay never hears of it.
 *
 * <p>{@link RazorpayWebhookHandler} marks the request as paid. If a webhook could have been missed, call
 * {@link #checkPayments}.
 */
public final class RazorpayGateway {

    /** How long a QR code can be paid by default. */
    public static final Duration DEFAULT_CLOSE_BY = Duration.ofMinutes(30);

    /** The longest time Razorpay allows for a single-use QR code. */
    public static final Duration MAX_CLOSE_BY = Duration.ofHours(2);

    /** The note that carries the payment reference to Razorpay and back. */
    static final String REFERENCE_NOTE = "qr_ivo_reference";

    /** Razorpay wants at least 2 minutes when the request arrives, so leave some time for the call. */
    private static final Duration MIN_REMAINING = Duration.ofSeconds(130);

    private static final Duration MIN_CLOSE_BY = Duration.ofMinutes(3);

    private static final System.Logger LOG = System.getLogger(RazorpayGateway.class.getName());

    private final RazorpayClient client;
    private final PaymentService payments;
    private final Duration closeBy;
    private final Clock clock;

    /**
     * Creates a gateway whose QR codes close after {@link #DEFAULT_CLOSE_BY}.
     *
     * @param client   the Razorpay client
     * @param payments the service that makes the payment requests
     */
    public RazorpayGateway(RazorpayClient client, PaymentService payments) {
        this(client, payments, DEFAULT_CLOSE_BY, Clock.systemUTC());
    }

    /**
     * Creates a gateway.
     *
     * @param client   the Razorpay client
     * @param payments the service that makes the payment requests. Its expiry should be a few minutes
     *                 longer than {@code closeBy}: a payment in the last second is reported a moment later,
     *                 and after the expiry it would need review
     * @param closeBy  how long a QR code can be paid, from 3 minutes to {@link #MAX_CLOSE_BY}
     * @param clock    the clock
     * @throws QrIvoException if {@code closeBy} is out of range
     */
    public RazorpayGateway(RazorpayClient client, PaymentService payments, Duration closeBy, Clock clock) {
        this.client = Objects.requireNonNull(client, "client");
        this.payments = Objects.requireNonNull(payments, "payments");
        this.clock = Objects.requireNonNull(clock, "clock");
        if (closeBy.compareTo(MIN_CLOSE_BY) < 0 || closeBy.compareTo(MAX_CLOSE_BY) > 0) {
            throw new QrIvoException("Razorpay close-by is " + closeBy.toSeconds()
                    + " seconds; expected 3 minutes to 2 hours");
        }
        this.closeBy = closeBy;
    }

    /**
     * Makes a QR code at Razorpay and saves it on the request. If the request already has one, e.g. after
     * a page reload, returns that without calling Razorpay.
     *
     * <p>The QR code closes when the request expires, if that is sooner than the configured time.
     *
     * @param request a stored, {@code PENDING} request
     * @return the stored request, with its {@link PaymentRequest#gatewayQr()}
     * @throws QrIvoException    if the request is not {@code PENDING} or expires in about 2 minutes or less
     * @throws RazorpayException if Razorpay refuses or can't be reached
     */
    public PaymentRequest createQr(PaymentRequest request) {
        if (request.gatewayQr() != null) {
            return request;
        }
        if (request.status() != PaymentStatus.PENDING) {
            throw new QrIvoException("A payment that is " + request.status() + " can't get a QR code");
        }
        Instant now = clock.instant();
        Instant closesAt = now.plus(closeBy);
        if (closesAt.isAfter(request.expiresAt())) {
            closesAt = request.expiresAt();
        }
        if (closesAt.isBefore(now.plus(MIN_REMAINING))) {
            throw new QrIvoException("The payment expires too soon for a Razorpay QR code, which needs at "
                    + "least 2 minutes; cancel it and create a new one");
        }
        Map<String, String> notes = new LinkedHashMap<>();
        notes.put(REFERENCE_NOTE, request.reference());
        notes.put("order_id", request.orderId());
        GatewayQr created = client.createQr(request.amount(), "Order " + request.orderId(), closesAt, notes);

        PaymentRequest stored;
        try {
            stored = payments.attachGatewayQr(request.id(), created);
        } catch (RuntimeException e) {
            closeUnused(created);       // e.g. cancelled meanwhile: nobody may pay this QR code
            throw e;
        }
        if (!stored.gatewayQr().id().equals(created.id())) {
            closeUnused(created);       // another thread was faster
        }
        return stored;
    }

    private void closeUnused(GatewayQr qr) {
        try {
            client.closeQr(qr.id());
        } catch (RazorpayException e) {
            LOG.log(System.Logger.Level.WARNING, "Could not close the unused Razorpay QR code " + qr.id()
                    + "; it was never shown and closes at " + qr.closesAt(), e);
        }
    }

    /**
     * Closes the request's QR code at Razorpay. Call it after a request was cancelled or expired. Does
     * nothing if there is no QR code, or Razorpay has closed it by itself already.
     *
     * @param request the request
     * @throws RazorpayException if Razorpay refuses or can't be reached
     */
    public void closeQr(PaymentRequest request) {
        GatewayQr qr = request.gatewayQr();
        if (qr != null && clock.instant().isBefore(qr.closesAt())) {
            client.closeQr(qr.id());
        }
    }

    /**
     * Asks Razorpay whether the request's QR code was paid, and records what it finds. Use it when a
     * webhook may have been missed. Recording a payment that a webhook reported too is harmless.
     *
     * @param request the request
     * @return the request as it is stored now, or {@code request} itself if Razorpay has no payment
     * @throws RazorpayException if Razorpay refuses or can't be reached
     */
    public PaymentRequest checkPayments(PaymentRequest request) {
        if (request.gatewayQr() == null) {
            return request;
        }
        PaymentRequest result = request;
        for (RazorpayPayment payment : client.fetchPayments(request.gatewayQr().id())) {
            if (payment.isReceived()) {
                result = payments.markPaid(request.reference(), payment.amount(),
                        PaymentSource.GATEWAY_API, payment.id());
            }
        }
        return result;
    }

    /**
     * Draws the QR code with qr-ivo's own generator. Razorpay only sends what this needs if it has
     * turned on the {@code qr_image_content} feature for your account.
     *
     * @param qr      the gateway's QR code
     * @param options size, margin and error correction
     * @return PNG bytes, or empty if you have to show {@link GatewayQr#imageUrl()} instead
     */
    public static Optional<byte[]> qrPng(GatewayQr qr, QrOptions options) {
        return Optional.ofNullable(qr.content()).map(content -> UpiQrGenerator.png(content, options));
    }

    /**
     * Same as {@link #qrPng}, as an SVG document.
     *
     * @param qr      the gateway's QR code
     * @param options size, margin and error correction
     * @return the SVG, or empty if you have to show {@link GatewayQr#imageUrl()} instead
     */
    public static Optional<String> qrSvg(GatewayQr qr, QrOptions options) {
        return Optional.ofNullable(qr.content()).map(content -> UpiQrGenerator.svg(content, options));
    }
}
