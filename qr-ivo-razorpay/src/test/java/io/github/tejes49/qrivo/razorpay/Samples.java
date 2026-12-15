package io.github.tejes49.qrivo.razorpay;

import io.github.tejes49.qrivo.core.Payee;
import io.github.tejes49.qrivo.payments.PaymentService;
import io.github.tejes49.qrivo.payments.PaymentStore;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.Optional;

/** Shared by the tests. Every key and secret is fake. */
final class Samples {

    static final String KEY_ID = "rzp_test_FakeKeyForTests";
    static final String KEY_SECRET = "fake-key-secret";
    static final String WEBHOOK_SECRET = "fake-webhook-secret";

    private Samples() {
    }

    /** A file from {@code resources/razorpay}; its README says which doc page each one is from. */
    static String doc(String name) {
        try (InputStream in = Samples.class.getResourceAsStream("/razorpay/" + name)) {
            // Git may check the file out with Windows line endings, which would change its signature.
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * The {@code qr_code.credited} sample from https://razorpay.com/docs/webhooks/qr-codes with the notes
     * that qr-ivo sets, and another amount and payment ID.
     */
    static String credited(String reference, long paise, String paymentId) {
        String sample = doc("qr-code-credited.json");
        String changed = sample
                .replace("\"Branch\": \"Bangalore - Rajaji Nagar\"", "\"qr_ivo_reference\": \"" + reference + "\"")
                .replace("\"amount\": 200,", "\"amount\": " + paise + ",")
                .replace("pay_HO2fEpc9JeOQU5", paymentId);
        if (!changed.contains(reference) || !changed.contains("\"amount\": " + paise + ",")
                || !changed.contains(paymentId)) {
            throw new AssertionError("The sample has changed");
        }
        return changed;
    }

    static String sign(String body, String secret) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new AssertionError(e);
        }
    }

    static PaymentService.Builder payments(PaymentStore store, Clock clock) {
        Payee shop = Payee.builder("shop").vpa("shop@okaxis").name("Test Shop").build();
        return PaymentService.builder(store, id -> Optional.of(shop)).clock(clock);
    }

    static final class FakeClock extends Clock {
        private volatile Instant now = Instant.parse("2027-01-10T10:00:00Z");

        void advance(Duration by) {
            now = now.plus(by);
        }

        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }
}
