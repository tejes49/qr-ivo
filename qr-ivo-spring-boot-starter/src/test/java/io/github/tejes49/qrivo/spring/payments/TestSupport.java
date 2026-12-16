package io.github.tejes49.qrivo.spring.payments;

import io.github.tejes49.qrivo.payments.GatewayQr;
import io.github.tejes49.qrivo.payments.PaymentConfirmation;
import io.github.tejes49.qrivo.payments.PaymentRequest;
import io.github.tejes49.qrivo.payments.PaymentReview;
import io.github.tejes49.qrivo.payments.PaymentStatus;
import io.github.tejes49.qrivo.payments.PendingNotification;
import org.h2.jdbcx.JdbcDataSource;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import javax.sql.DataSource;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

/** Shared by the payment tests. Every key and secret here is fake. */
final class TestSupport {

    static final Instant T0 = Instant.parse("2027-01-10T10:00:00Z");
    static final String KEY_ID = "rzp_test_FakeKeyForTests";
    static final String KEY_SECRET = "fake-key-secret-1";
    static final String WEBHOOK_SECRET = "fake-webhook-secret-1";

    private TestSupport() {
    }

    /** A clock that only moves when a test says so. */
    static final class MutableClock extends Clock {
        private volatile Instant now = T0;

        void advance(Duration by) {
            now = now.plus(by);
        }

        void set(Instant instant) {
            now = instant;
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

    /** A fresh in-memory H2 database in the given compatibility mode, with one of the schema files run. */
    static DataSource h2(String mode, String schema) {
        JdbcDataSource ds = new JdbcDataSource();
        String modeSetting = mode == null ? "" : ";MODE=" + mode + ";DATABASE_TO_LOWER=TRUE";
        ds.setURL("jdbc:h2:mem:qrivo" + UUID.randomUUID().toString().replace("-", "")
                + ";DB_CLOSE_DELAY=-1" + modeSetting);
        runScript(ds, "/qr-ivo/" + schema);
        return ds;
    }

    static void runScript(DataSource ds, String resource) {
        String script;
        try (InputStream in = TestSupport.class.getResourceAsStream(resource)) {
            script = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        StringBuilder sql = new StringBuilder();
        for (String line : script.split("\n")) {
            if (!line.strip().startsWith("--")) {
                sql.append(line).append('\n');
            }
        }
        try (Connection c = ds.getConnection(); Statement s = c.createStatement()) {
            for (String statement : sql.toString().split(";")) {
                if (!statement.isBlank()) {
                    s.execute(statement);
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Schema " + resource + " failed: " + e.getMessage(), e);
        }
    }

    /** A request with every field chosen by the test. */
    static PaymentRequest request(String id, String orderId, String reference, PaymentStatus status,
                                  Instant createdAt, GatewayQr qr, PaymentConfirmation confirmation,
                                  List<PaymentReview> reviews, Instant notifiedAt, PendingNotification pending,
                                  String note, long version) {
        return new PaymentRequest(id, orderId, "shop", new BigDecimal("499.00"), "INR", reference, note, qr, status,
                createdAt, createdAt.plus(Duration.ofMinutes(35)),
                status == PaymentStatus.PAID ? createdAt.plusSeconds(60) : null, confirmation, reviews, notifiedAt,
                pending, version);
    }

    static PaymentRequest pending(String id, String orderId, String reference) {
        return request(id, orderId, reference, PaymentStatus.PENDING, T0, null, null, List.of(), null, null, null, 0);
    }

    /** The same request in another state, one version later. */
    static PaymentRequest next(PaymentRequest p, PaymentStatus status, GatewayQr qr) {
        return new PaymentRequest(p.id(), p.orderId(), p.payeeId(), p.amount(), p.currency(), p.reference(), p.note(),
                qr, status, p.createdAt(), p.expiresAt(), p.paidAt(), p.confirmation(), p.reviews(), p.notifiedAt(),
                p.pendingNotification(), p.version() + 1);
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

    /**
     * A {@code qr_code.credited} webhook in the shape of Razorpay's doc sample
     * (https://razorpay.com/docs/webhooks/qr-codes), shortened, with the notes that qr-ivo sets.
     */
    static String credited(String qrId, String reference, long paise, String paymentId) {
        return """
                {
                  "entity": "event",
                  "account_id": "acc_FakeAccount01",
                  "event": "qr_code.credited",
                  "contains": ["payment", "qr_code"],
                  "payload": {
                    "payment": {
                      "entity": {
                        "id": "%s",
                        "entity": "payment",
                        "amount": %d,
                        "currency": "INR",
                        "status": "captured",
                        "method": "upi",
                        "captured": true,
                        "notes": [],
                        "created_at": 1799999999
                      }
                    },
                    "qr_code": {
                      "entity": {
                        "id": "%s",
                        "entity": "qr_code",
                        "usage": "single_use",
                        "type": "upi_qr",
                        "fixed_amount": true,
                        "status": "active",
                        "notes": {"qr_ivo_reference": "%s", "order_id": "ORD1"}
                      }
                    }
                  },
                  "created_at": 1799999999
                }
                """.formatted(paymentId, paise, qrId, reference);
    }

    /** Razorpay's answer to "create QR code", shortened from its doc sample. */
    static String qrCreated(String qrId, long paise, Instant closeBy, String imageContent) {
        String content = imageContent == null ? "" : "\"image_content\": \"" + imageContent + "\",";
        return """
                {
                  "id": "%s",
                  "entity": "qr_code",
                  "created_at": 1799999000,
                  "name": "Fake Store",
                  "usage": "single_use",
                  "type": "upi_qr",
                  "image_url": "https://rzp.io/i/FakeImage",
                  %s
                  "payment_amount": %d,
                  "status": "active",
                  "fixed_amount": true,
                  "close_by": %d
                }
                """.formatted(qrId, content, paise, closeBy.getEpochSecond());
    }

    /** Razorpay's list of payments for a QR code, with one captured payment. */
    static String qrPayments(String paymentId, long paise) {
        return """
                {"entity": "collection", "count": 1, "items": [
                  {"id": "%s", "entity": "payment", "amount": %d, "currency": "INR", "status": "captured",
                   "method": "upi", "captured": true, "created_at": 1799999999}
                ]}
                """.formatted(paymentId, paise);
    }
}
