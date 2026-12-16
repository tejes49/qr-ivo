package io.github.tejes49.qrivo.spring.web;

import io.github.tejes49.qrivo.core.QrIvoException;
import io.github.tejes49.qrivo.core.QrOptions;
import io.github.tejes49.qrivo.core.UpiQrGenerator;
import io.github.tejes49.qrivo.payments.GatewayQr;
import io.github.tejes49.qrivo.payments.PaymentRequest;
import io.github.tejes49.qrivo.payments.PaymentService;
import io.github.tejes49.qrivo.payments.PaymentStatus;
import io.github.tejes49.qrivo.payments.PaymentStore;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Read-only endpoints for payment requests that the app created with {@link PaymentService}:
 *
 * <ul>
 *   <li>{@code GET {base-path}/payments/{id}/qr?format=png|svg&size=} returns the QR code image</li>
 *   <li>{@code GET {base-path}/payments/{id}/status} returns only {@code {"status":"PENDING"}}</li>
 * </ul>
 *
 * <p><b>No endpoint creates or confirms a payment.</b> The app calls {@link PaymentService#create} in its
 * own checkout, with the price from its own database, and {@link PaymentService#confirmManually} behind
 * its own admin login. {@code {id}} is the request's random ID, never the order ID or the reference.
 *
 * <p>With a gateway (Razorpay), only the gateway's QR code is shown, never the link from
 * {@link PaymentService}: that link pays the UPI ID directly, and the gateway never hears of it.
 *
 * <p>Unknown IDs give {@code 404}; requests that can no longer be paid give {@code 410}; bad parameters
 * give {@code 400}, all with {@code {"error":"...","errors":["..."]}}. The exception handler lives in this
 * controller, so it never changes error handling for the rest of the application.
 */
@RestController
@RequestMapping("${qr-ivo.web.base-path:/qr-ivo}/payments")
public class QrIvoPaymentsController {

    private static final Pattern ID = Pattern.compile("^[A-Za-z0-9_-]{1,64}$");

    private final PaymentService payments;
    private final PaymentStore store;
    private final QrOptions qrOptions;
    private final int maxSize;
    private final boolean gatewayOnly;
    private final Clock clock;

    /**
     * Creates the controller.
     *
     * @param payments    the payment service
     * @param store       the store that {@code payments} uses
     * @param qrOptions   size, margin and error correction of the QR codes
     * @param maxSize     the largest {@code size} a request may ask for ({@code qr-ivo.web.max-size})
     * @param gatewayOnly {@code true} if requests are paid through a gateway, so only its QR code may be shown
     * @param clock       the clock
     * @throws QrIvoException if {@code maxSize} is out of range or below {@code qr-ivo.qr.size}
     */
    public QrIvoPaymentsController(PaymentService payments, PaymentStore store, QrOptions qrOptions, int maxSize,
                                   boolean gatewayOnly, Clock clock) {
        this.payments = Objects.requireNonNull(payments, "payments");
        this.store = Objects.requireNonNull(store, "store");
        this.qrOptions = Objects.requireNonNull(qrOptions, "qrOptions");
        WebSupport.checkMaxSize(maxSize, qrOptions);
        this.maxSize = maxSize;
        this.gatewayOnly = gatewayOnly;
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * Returns the status of a payment request, and nothing else: no amount, no payee, no order ID.
     *
     * @param id the request's ID
     * @return {@code {"status":"PAID"}}, or 404
     */
    @GetMapping("/{id}/status")
    public ResponseEntity<byte[]> status(@PathVariable("id") String id) {
        Optional<PaymentRequest> request = find(id);
        if (request.isEmpty()) {
            return unknown();
        }
        return WebSupport.json(HttpStatus.OK, "{\"status\":\"" + request.get().status().name() + "\"}");
    }

    /**
     * Returns the QR code of a payment request that can still be paid.
     *
     * @param id     the request's ID
     * @param format {@code png} (default) or {@code svg}
     * @param size   width and height in pixels; defaults to {@code qr-ivo.qr.size}
     * @return the image; a redirect to the gateway's image if it sent no QR content; or 404, 410, 400 or 503
     */
    @GetMapping("/{id}/qr")
    public ResponseEntity<byte[]> qr(@PathVariable("id") String id,
                                     @RequestParam(name = "format", required = false) String format,
                                     @RequestParam(name = "size", required = false) String size) {
        Optional<PaymentRequest> found = find(id);
        if (found.isEmpty()) {
            return unknown();
        }
        PaymentRequest request = found.get();
        if (request.status() != PaymentStatus.PENDING || request.isOverdue(clock.instant())) {
            return gone();
        }
        List<String> errors = new ArrayList<>();
        boolean svg = WebSupport.parseSvg(format, errors);
        QrOptions options = WebSupport.parseOptions(qrOptions, maxSize, size, errors);
        if (!errors.isEmpty()) {
            throw new QrIvoException(errors);
        }
        String content;
        if (gatewayOnly) {
            GatewayQr qr = request.gatewayQr();
            if (qr == null) {
                String message = "The payment gateway's QR code is not ready; try again later";
                return WebSupport.error(HttpStatus.SERVICE_UNAVAILABLE, message, List.of(message));
            }
            if (!clock.instant().isBefore(qr.closesAt())) {
                return gone();
            }
            if (qr.content() == null) {
                return ResponseEntity.status(HttpStatus.FOUND).headers(WebSupport.commonHeaders())
                        .location(URI.create(qr.imageUrl())).build();
            }
            content = qr.content();
        } else {
            content = link(request);
        }
        return svg
                ? WebSupport.ok(WebSupport.IMAGE_SVG, UpiQrGenerator.svg(content, options).getBytes(StandardCharsets.UTF_8))
                : WebSupport.ok(MediaType.IMAGE_PNG, UpiQrGenerator.png(content, options));
    }

    /**
     * Turns invalid input from <b>this controller only</b> into {@code 400}.
     *
     * @param e the validation failure
     * @return the 400 response
     */
    @ExceptionHandler(QrIvoException.class)
    public ResponseEntity<byte[]> badRequest(QrIvoException e) {
        return WebSupport.error(HttpStatus.BAD_REQUEST, e.getMessage(), e.getErrors());
    }

    private Optional<PaymentRequest> find(String id) {
        return id != null && ID.matcher(id).matches() ? store.findById(id) : Optional.empty();
    }

    /** A broken payee is the server's fault, not the caller's: never a 400. */
    private String link(PaymentRequest request) {
        try {
            return payments.link(request);
        } catch (QrIvoException e) {
            IllegalStateException failure = new IllegalStateException(
                    "Can't build the link of payment " + request.id() + "; check its payee");
            failure.addSuppressed(e);
            throw failure;
        }
    }

    /** Never echoes the ID, so nothing a caller sends ends up in the page. */
    private static ResponseEntity<byte[]> unknown() {
        String message = "Unknown payment";
        return WebSupport.error(HttpStatus.NOT_FOUND, message, List.of(message));
    }

    private static ResponseEntity<byte[]> gone() {
        String message = "This payment can no longer be paid";
        return WebSupport.error(HttpStatus.GONE, message, List.of(message));
    }
}
