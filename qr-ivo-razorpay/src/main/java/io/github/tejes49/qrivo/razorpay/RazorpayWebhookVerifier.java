package io.github.tejes49.qrivo.razorpay;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;

/**
 * Checks that a webhook really comes from Razorpay: its {@code X-Razorpay-Signature} header must be the
 * HMAC-SHA256 of the body, in hex, with your webhook secret as the key. Thread-safe.
 *
 * @see <a href="https://razorpay.com/docs/webhooks/validate-test/">Razorpay: validate webhooks</a>
 */
public final class RazorpayWebhookVerifier {

    /** The header with the signature. */
    public static final String SIGNATURE_HEADER = "X-Razorpay-Signature";

    private static final String ALGORITHM = "HmacSHA256";

    private final SecretKeySpec key;

    /**
     * Creates a verifier.
     *
     * @param webhookSecret the secret you entered for the webhook in Razorpay's dashboard. It is not the
     *                      API key secret, and test and live mode have their own. If it is {@code null} or
     *                      blank, every webhook is rejected
     */
    public RazorpayWebhookVerifier(String webhookSecret) {
        this.key = webhookSecret == null || webhookSecret.isBlank() ? null
                : new SecretKeySpec(webhookSecret.getBytes(StandardCharsets.UTF_8), ALGORITHM);
    }

    /**
     * Checks a signature in constant time.
     *
     * @param rawBody   the request body exactly as received. JSON that was parsed and written again has
     *                  another signature
     * @param signature the value of the {@link #SIGNATURE_HEADER} header, or {@code null} if missing
     * @return {@code true} only if the body was signed with this secret
     */
    public boolean isValid(byte[] rawBody, String signature) {
        if (key == null || rawBody == null || signature == null) {
            return false;
        }
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(key);
            String expected = HexFormat.of().formatHex(mac.doFinal(rawBody));
            return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                    signature.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Every Java runtime has " + ALGORITHM, e);
        }
    }
}
