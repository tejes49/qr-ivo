package io.github.tejes49.qrivo.payments;

import io.github.tejes49.qrivo.core.QrIvoException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * A QR code that a payment gateway made for a {@link PaymentRequest}. Immutable. At least one of
 * {@code content} and {@code imageUrl} is set.
 *
 * @param id       the gateway's ID for the QR code
 * @param content  the {@code upi://} link inside the QR code, or {@code null} if the gateway doesn't
 *                 tell. With it, qr-ivo can draw the QR code itself
 * @param imageUrl {@code https://} address of the gateway's own image, or {@code null}
 * @param closesAt when the gateway stops accepting payments for it
 */
public record GatewayQr(String id, String content, String imageUrl, Instant closesAt) {

    private static final int MAX_LENGTH = 2000;

    /**
     * Checks every field.
     *
     * @throws QrIvoException listing every problem found
     */
    public GatewayQr {
        content = content == null || content.isBlank() ? null : content;
        imageUrl = imageUrl == null || imageUrl.isBlank() ? null : imageUrl;
        List<String> errors = new ArrayList<>();
        Checks.externalId(id, errors);
        if (content == null && imageUrl == null) {
            errors.add("A gateway QR code needs its content or an image URL");
        }
        if (content != null && !content.startsWith("upi://")) {
            errors.add("QR content must start with upi://");
        }
        if (imageUrl != null && !imageUrl.startsWith("https://")) {
            errors.add("QR image URL must start with https://");
        }
        if ((content != null && content.length() > MAX_LENGTH)
                || (imageUrl != null && imageUrl.length() > MAX_LENGTH)) {
            errors.add("QR content and image URL may have at most " + MAX_LENGTH + " chars");
        }
        Checks.notNull("Closing time", closesAt, errors);
        Checks.throwIfAny("Invalid gateway QR code", errors);
    }
}
