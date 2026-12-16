package io.github.tejes49.qrivo.spring.web;

import io.github.tejes49.qrivo.razorpay.RazorpayWebhookHandler;
import io.github.tejes49.qrivo.razorpay.RazorpayWebhookVerifier;
import jakarta.servlet.http.HttpServletRequest;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Objects;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Receives Razorpay webhooks at {@code POST {base-path}/webhooks/razorpay}.
 *
 * <p>The body is read <b>as raw bytes</b>, exactly as sent, and its {@code X-Razorpay-Signature} is
 * checked before anything parses it. A missing or wrong signature gives {@code 400} and changes nothing.
 * Other events give {@code 200}. If recording the payment fails, the answer is {@code 500}, so Razorpay
 * sends the webhook again.
 *
 * <p>If your app uses Spring Security, allow this path without login and without a CSRF token: the
 * signature is what proves the request comes from Razorpay.
 */
@RestController
@RequestMapping("${qr-ivo.web.base-path:/qr-ivo}/webhooks")
public class QrIvoRazorpayWebhookController {

    /** Razorpay's webhooks are a few kilobytes; anything much bigger is not one of them. */
    static final int MAX_BODY_BYTES = 1024 * 1024;

    private static final System.Logger LOG = System.getLogger(QrIvoRazorpayWebhookController.class.getName());

    private final RazorpayWebhookHandler handler;

    /**
     * Creates the controller.
     *
     * @param handler checks the signature and records the payment
     */
    public QrIvoRazorpayWebhookController(RazorpayWebhookHandler handler) {
        this.handler = Objects.requireNonNull(handler, "handler");
    }

    /**
     * Handles one webhook.
     *
     * @param request the HTTP request; its body is read here, as raw bytes
     * @return 200, 400 for a bad signature, or 413 for a body over 1 MiB
     * @throws IOException if the body can't be read
     */
    @PostMapping("/razorpay")
    public ResponseEntity<byte[]> razorpay(HttpServletRequest request) throws IOException {
        byte[] body = readAtMost(request.getInputStream(), MAX_BODY_BYTES);
        if (body == null) {
            String message = "Webhook body is larger than " + MAX_BODY_BYTES + " bytes";
            return WebSupport.error(HttpStatusCode.valueOf(413), message, List.of(message));
        }
        RazorpayWebhookHandler.Result result =
                handler.handle(body, request.getHeader(RazorpayWebhookVerifier.SIGNATURE_HEADER));
        if (result == RazorpayWebhookHandler.Result.REJECTED) {
            String message = "Missing or invalid " + RazorpayWebhookVerifier.SIGNATURE_HEADER;
            return WebSupport.error(HttpStatus.BAD_REQUEST, message, List.of(message));
        }
        return WebSupport.json(HttpStatus.OK, "{\"status\":\"" + result.name() + "\"}");
    }

    /**
     * Answers {@code 500} if a signed webhook couldn't be recorded, so Razorpay sends it again. Local to
     * this controller.
     *
     * @param e the failure
     * @return the 500 response, without details
     */
    @ExceptionHandler(RuntimeException.class)
    public ResponseEntity<byte[]> failed(RuntimeException e) {
        LOG.log(System.Logger.Level.ERROR, "Could not handle a Razorpay webhook; Razorpay will send it again", e);
        String message = "Could not handle the webhook";
        return WebSupport.error(HttpStatus.INTERNAL_SERVER_ERROR, message, List.of(message));
    }

    /** {@code null} if there are more than {@code max} bytes. */
    private static byte[] readAtMost(InputStream in, int max) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int total = 0;
        for (int n; (n = in.read(buffer)) != -1; ) {
            total += n;
            if (total > max) {
                return null;
            }
            out.write(buffer, 0, n);
        }
        return out.toByteArray();
    }
}
