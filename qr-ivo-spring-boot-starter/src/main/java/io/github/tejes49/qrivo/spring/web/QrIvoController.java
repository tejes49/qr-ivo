package io.github.tejes49.qrivo.spring.web;

import io.github.tejes49.qrivo.core.QrIvoException;
import io.github.tejes49.qrivo.core.QrOptions;
import io.github.tejes49.qrivo.core.UpiPayment;
import io.github.tejes49.qrivo.spring.QrIvo;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST endpoints for UPI payment QR codes and links.
 *
 * <ul>
 *   <li>{@code GET {base-path}/qr?amount=&note=&ref=&payee=&format=png|svg&size=} returns an image</li>
 *   <li>{@code GET {base-path}/link?amount=&note=&ref=&payee=} returns {@code {"link":"upi://pay?..."}}</li>
 * </ul>
 *
 * <p>All parameters are optional. {@code payee} is the <b>ID</b> of a known payee, never a UPI ID:
 * UPI IDs only come from config or the app's payee registry, so nobody can use this server to make
 * QR codes that pay someone else. An unknown ID gives {@code 404}; without the parameter, the
 * default payee is used.
 *
 * <p>Invalid input gives {@code 400} with {@code {"error":"...","errors":["..."]}}. The
 * exception handler lives in this controller, so it never changes error handling for
 * the rest of the application.
 */
@RestController
@RequestMapping("${qr-ivo.web.base-path:/qr-ivo}")
public class QrIvoController {

    /** Longest amount text accepted, so huge inputs are never parsed. */
    static final int MAX_AMOUNT_TEXT_LENGTH = 20;

    private static final MediaType IMAGE_SVG = MediaType.parseMediaType("image/svg+xml");

    private final QrIvo qrIvo;
    private final int maxSize;
    private final Set<String> allowedPayees; // null = every payee

    /**
     * Creates the controller.
     *
     * @param qrIvo   the bean that builds links and QR codes
     * @param maxSize the largest {@code size} a request may ask for ({@code qr-ivo.web.max-size})
     * @throws QrIvoException if {@code maxSize} is out of range or below {@code qr-ivo.qr.size}
     */
    public QrIvoController(QrIvo qrIvo, int maxSize) {
        this(qrIvo, maxSize, null);
    }

    /**
     * Creates the controller.
     *
     * @param qrIvo         the bean that builds links and QR codes
     * @param maxSize       the largest {@code size} a request may ask for ({@code qr-ivo.web.max-size})
     * @param allowedPayees the payee IDs a request may name, or {@code null} for every payee
     * @throws QrIvoException if {@code maxSize} is out of range or below {@code qr-ivo.qr.size}
     */
    public QrIvoController(QrIvo qrIvo, int maxSize, Collection<String> allowedPayees) {
        List<String> errors = new ArrayList<>();
        if (maxSize < QrOptions.MIN_SIZE || maxSize > QrOptions.MAX_SIZE) {
            errors.add("qr-ivo.web.max-size: " + maxSize + " must be between "
                    + QrOptions.MIN_SIZE + " and " + QrOptions.MAX_SIZE);
        } else if (qrIvo.qrOptions().size() > maxSize) {
            errors.add("qr-ivo.web.max-size: " + maxSize + " is smaller than qr-ivo.qr.size "
                    + qrIvo.qrOptions().size() + ", so the default QR could never be served");
        }
        if (!errors.isEmpty()) {
            throw new QrIvoException("Invalid qr-ivo configuration", errors);
        }
        this.qrIvo = qrIvo;
        this.maxSize = maxSize;
        this.allowedPayees = allowedPayees != null ? Set.copyOf(allowedPayees) : null;
    }

    /**
     * Returns a payment QR code image.
     *
     * @param amount amount in rupees, e.g. {@code 499} or {@code 499.50}; omit to let the customer type it
     * @param note   note shown to the customer
     * @param ref    transaction reference, e.g. an order ID
     * @param format {@code png} (default) or {@code svg}
     * @param size   width and height in pixels; defaults to {@code qr-ivo.qr.size}
     * @param payee  ID of a known payee (never a UPI ID); omit for the default payee
     * @return the image, or 400 (404 for an unknown payee) with a JSON error
     */
    @GetMapping("/qr")
    public ResponseEntity<byte[]> qr(
            @RequestParam(name = "amount", required = false) String amount,
            @RequestParam(name = "note", required = false) String note,
            @RequestParam(name = "ref", required = false) String ref,
            @RequestParam(name = "format", required = false) String format,
            @RequestParam(name = "size", required = false) String size,
            @RequestParam(name = "payee", required = false) String payee) {
        Optional<QrIvo> target = target(payee);
        if (target.isEmpty()) {
            return unknownPayee(payee);
        }
        List<String> errors = new ArrayList<>();
        boolean svg = parseSvg(format, errors);
        QrOptions options = parseOptions(size, errors);
        UpiPayment payment = parsePayment(target.get(), amount, note, ref, errors);
        if (!errors.isEmpty()) {
            throw new QrIvoException(errors);
        }
        if (svg) {
            byte[] body = target.get().qrSvg(payment, options).getBytes(StandardCharsets.UTF_8);
            return ok(IMAGE_SVG, body);
        }
        return ok(MediaType.IMAGE_PNG, target.get().qrPng(payment, options));
    }

    /**
     * Returns a QR code image for the default payee. Kept for code that calls this class directly.
     *
     * @param amount amount in rupees
     * @param note   note shown to the customer
     * @param ref    transaction reference
     * @param format {@code png} (default) or {@code svg}
     * @param size   width and height in pixels
     * @return the image
     */
    public ResponseEntity<byte[]> qr(String amount, String note, String ref, String format, String size) {
        return qr(amount, note, ref, format, size, null);
    }

    /**
     * Returns a payment link as JSON: {@code {"link":"upi://pay?..."}}.
     *
     * @param amount amount in rupees; omit to let the customer type it
     * @param note   note shown to the customer
     * @param ref    transaction reference, e.g. an order ID
     * @param payee  ID of a known payee (never a UPI ID); omit for the default payee
     * @return the link as JSON, or 400 (404 for an unknown payee) with a JSON error
     */
    @GetMapping("/link")
    public ResponseEntity<byte[]> link(
            @RequestParam(name = "amount", required = false) String amount,
            @RequestParam(name = "note", required = false) String note,
            @RequestParam(name = "ref", required = false) String ref,
            @RequestParam(name = "payee", required = false) String payee) {
        Optional<QrIvo> target = target(payee);
        if (target.isEmpty()) {
            return unknownPayee(payee);
        }
        List<String> errors = new ArrayList<>();
        UpiPayment payment = parsePayment(target.get(), amount, note, ref, errors);
        if (!errors.isEmpty()) {
            throw new QrIvoException(errors);
        }
        String json = "{\"link\":" + Json.quote(target.get().link(payment)) + "}";
        return ok(MediaType.APPLICATION_JSON, json.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Returns a link for the default payee. Kept for code that calls this class directly.
     *
     * @param amount amount in rupees
     * @param note   note shown to the customer
     * @param ref    transaction reference
     * @return the link as JSON
     */
    public ResponseEntity<byte[]> link(String amount, String note, String ref) {
        return link(amount, note, ref, null);
    }

    /**
     * Turns invalid input from <b>this controller only</b> into {@code 400}
     * {@code {"error":"...","errors":["..."]}}.
     *
     * @param e the validation failure
     * @return the 400 response
     */
    @ExceptionHandler(QrIvoException.class)
    public ResponseEntity<byte[]> badRequest(QrIvoException e) {
        return error(HttpStatus.BAD_REQUEST, e.getMessage(), e.getErrors());
    }

    private static ResponseEntity<byte[]> error(HttpStatus status, String message, List<String> errors) {
        StringBuilder json = new StringBuilder("{\"error\":").append(Json.quote(message))
                .append(",\"errors\":[");
        for (int i = 0; i < errors.size(); i++) {
            json.append(i > 0 ? "," : "").append(Json.quote(errors.get(i)));
        }
        json.append("]}");
        return ResponseEntity.status(status)
                .headers(commonHeaders())
                .contentType(MediaType.APPLICATION_JSON)
                .body(json.toString().getBytes(StandardCharsets.UTF_8));
    }

    // ---------- payee ----------

    /**
     * Only a missing parameter means the default payee. A blank one is unknown: a page that forgot to
     * fill it in must not quietly send the money to someone else.
     */
    private Optional<QrIvo> target(String payee) {
        if (payee == null) {
            return Optional.of(qrIvo);
        }
        if (allowedPayees != null && !allowedPayees.contains(payee)) {
            return Optional.empty();
        }
        try {
            return qrIvo.findPayee(payee);
        } catch (QrIvoException e) {
            // The app's registry returned a bad payee: a server error, not the caller's mistake. Not set
            // as the cause, because Spring would then find our 400 handler and reveal the details.
            IllegalStateException failure =
                    new IllegalStateException("Payee '" + shorten(payee) + "' from the PayeeRegistry is invalid");
            failure.addSuppressed(e);
            throw failure;
        }
    }

    /** The same answer for unknown and not-allowed payees, so callers can't tell which ones exist. */
    private static ResponseEntity<byte[]> unknownPayee(String payee) {
        String message = "Unknown payee '" + shorten(payee) + "'";
        return error(HttpStatus.NOT_FOUND, message, List.of(message));
    }

    // ---------- parsing ----------

    private static boolean parseSvg(String format, List<String> errors) {
        if (isBlank(format)) {
            return false;
        }
        switch (format.trim().toLowerCase(Locale.ROOT)) {
            case "png":
                return false;
            case "svg":
                return true;
            default:
                errors.add("Invalid format '" + shorten(format) + "': expected png or svg");
                return false;
        }
    }

    private QrOptions parseOptions(String size, List<String> errors) {
        if (isBlank(size)) {
            return qrIvo.qrOptions();
        }
        int value;
        try {
            value = Integer.parseInt(size.trim());
        } catch (NumberFormatException e) {
            errors.add("Invalid size '" + shorten(size) + "': expected a whole number of pixels, e.g. 300");
            return qrIvo.qrOptions();
        }
        if (value > maxSize) {
            errors.add("Size " + value + " is too large; max is " + maxSize);
            return qrIvo.qrOptions();
        }
        try {
            return qrIvo.qrOptions().withSize(value);
        } catch (QrIvoException e) {
            errors.addAll(e.getErrors());
            return qrIvo.qrOptions();
        }
    }

    /** The UPI ID is never taken from the request: {@link QrIvo#payment()} fills it in. */
    private static UpiPayment parsePayment(QrIvo target, String amount, String note, String ref,
            List<String> errors) {
        BigDecimal parsedAmount = parseAmount(amount, errors);
        try {
            return target.payment().amount(parsedAmount).note(note).transactionRef(ref).build();
        } catch (QrIvoException e) {
            errors.addAll(e.getErrors());
            return null;
        }
    }

    private static BigDecimal parseAmount(String amount, List<String> errors) {
        if (isBlank(amount)) {
            return null;
        }
        String text = amount.trim();
        if (text.length() > MAX_AMOUNT_TEXT_LENGTH) {
            errors.add("Invalid amount: " + text.length() + " characters is too long;"
                    + " expected a number like 499 or 499.50");
            return null;
        }
        try {
            return new BigDecimal(text);
        } catch (NumberFormatException e) {
            errors.add("Invalid amount '" + text + "': expected a number like 499 or 499.50");
            return null;
        }
    }

    // ---------- helpers ----------

    private static ResponseEntity<byte[]> ok(MediaType type, byte[] body) {
        return ResponseEntity.ok().headers(commonHeaders()).contentType(type).body(body);
    }

    private static HttpHeaders commonHeaders() {
        HttpHeaders headers = new HttpHeaders();
        headers.setCacheControl(CacheControl.noStore()); // every payment QR is different
        headers.set("X-Content-Type-Options", "nosniff");
        return headers;
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    /** Keeps echoed user input short in error messages. */
    private static String shorten(String s) {
        return s.length() <= 20 ? s : s.substring(0, 20) + "...";
    }

    /** Minimal JSON string encoding, so the starter needs no JSON library. */
    static final class Json {

        private Json() {
        }

        static String quote(String s) {
            StringBuilder b = new StringBuilder(s.length() + 2).append('"');
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                switch (c) {
                    case '"' -> b.append("\\\"");
                    case '\\' -> b.append("\\\\");
                    case '\n' -> b.append("\\n");
                    case '\r' -> b.append("\\r");
                    case '\t' -> b.append("\\t");
                    // Escape HTML-significant and JS line-separator characters too, so the
                    // JSON is safe even if someone embeds it in a page.
                    case '<', '>', '&', ' ', ' ' -> b.append(String.format("\\u%04x", (int) c));
                    default -> {
                        if (c < 0x20) {
                            b.append(String.format("\\u%04x", (int) c));
                        } else {
                            b.append(c);
                        }
                    }
                }
            }
            return b.append('"').toString();
        }
    }
}
