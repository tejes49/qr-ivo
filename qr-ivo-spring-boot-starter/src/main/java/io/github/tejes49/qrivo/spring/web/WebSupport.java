package io.github.tejes49.qrivo.spring.web;

import io.github.tejes49.qrivo.core.QrIvoException;
import io.github.tejes49.qrivo.core.QrOptions;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

/** Responses and parameters shared by qr-ivo's controllers, so they all answer the same way. */
final class WebSupport {

    static final MediaType IMAGE_SVG = MediaType.parseMediaType("image/svg+xml");

    private WebSupport() {
    }

    /** Fails at startup if {@code qr-ivo.web.max-size} is out of range or below {@code qr-ivo.qr.size}. */
    static void checkMaxSize(int maxSize, QrOptions defaults) {
        String error = null;
        if (maxSize < QrOptions.MIN_SIZE || maxSize > QrOptions.MAX_SIZE) {
            error = "qr-ivo.web.max-size: " + maxSize + " must be between "
                    + QrOptions.MIN_SIZE + " and " + QrOptions.MAX_SIZE;
        } else if (defaults.size() > maxSize) {
            error = "qr-ivo.web.max-size: " + maxSize + " is smaller than qr-ivo.qr.size "
                    + defaults.size() + ", so the default QR could never be served";
        }
        if (error != null) {
            throw new QrIvoException("Invalid qr-ivo configuration", List.of(error));
        }
    }

    static ResponseEntity<byte[]> ok(MediaType type, byte[] body) {
        return ResponseEntity.ok().headers(commonHeaders()).contentType(type).body(body);
    }

    static ResponseEntity<byte[]> json(HttpStatusCode status, String json) {
        return ResponseEntity.status(status).headers(commonHeaders()).contentType(MediaType.APPLICATION_JSON)
                .body(json.getBytes(StandardCharsets.UTF_8));
    }

    /** {@code {"error":"...","errors":["...","..."]}}. */
    static ResponseEntity<byte[]> error(HttpStatusCode status, String message, List<String> errors) {
        StringBuilder json = new StringBuilder("{\"error\":").append(QrIvoController.Json.quote(message))
                .append(",\"errors\":[");
        for (int i = 0; i < errors.size(); i++) {
            json.append(i > 0 ? "," : "").append(QrIvoController.Json.quote(errors.get(i)));
        }
        json.append("]}");
        return json(status, json.toString());
    }

    static HttpHeaders commonHeaders() {
        HttpHeaders headers = new HttpHeaders();
        headers.setCacheControl(CacheControl.noStore()); // every payment QR is different
        headers.set("X-Content-Type-Options", "nosniff");
        return headers;
    }

    static boolean parseSvg(String format, List<String> errors) {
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

    static QrOptions parseOptions(QrOptions defaults, int maxSize, String size, List<String> errors) {
        if (isBlank(size)) {
            return defaults;
        }
        int value;
        try {
            value = Integer.parseInt(size.trim());
        } catch (NumberFormatException e) {
            errors.add("Invalid size '" + shorten(size) + "': expected a whole number of pixels, e.g. 300");
            return defaults;
        }
        if (value > maxSize) {
            errors.add("Size " + value + " is too large; max is " + maxSize);
            return defaults;
        }
        try {
            return defaults.withSize(value);
        } catch (QrIvoException e) {
            errors.addAll(e.getErrors());
            return defaults;
        }
    }

    static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    /** Keeps echoed user input short in error messages. */
    static String shorten(String s) {
        return s.length() <= 20 ? s : s.substring(0, 20) + "...";
    }
}
