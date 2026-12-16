package io.github.tejes49.qrivo.spring.payments;

import io.github.tejes49.qrivo.core.QrIvoException;
import io.github.tejes49.qrivo.payments.GatewayQr;
import io.github.tejes49.qrivo.payments.PaymentConfirmation;
import io.github.tejes49.qrivo.payments.PaymentEvent;
import io.github.tejes49.qrivo.payments.PaymentRequest;
import io.github.tejes49.qrivo.payments.PaymentReview;
import io.github.tejes49.qrivo.payments.PaymentSource;
import io.github.tejes49.qrivo.payments.PaymentStatus;
import io.github.tejes49.qrivo.payments.PaymentStore;
import io.github.tejes49.qrivo.payments.PendingNotification;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Keeps payment requests in two tables, {@code qr_ivo_payment} and {@code qr_ivo_payment_review}.
 * Create them first with {@code qr-ivo/schema-h2.sql}, {@code schema-postgresql.sql} or
 * {@code schema-mysql.sql} from this jar, e.g. through Flyway, Liquibase or {@code spring.sql.init}.
 * Thread-safe, and safe with several servers on one database.
 *
 * <p><b>Every call uses its own connection and its own transaction</b>, committed before it returns,
 * even inside your own {@code @Transactional} method. So a change is stored before any listener hears
 * of it, and a rollback of your transaction doesn't undo it. Times are stored as milliseconds since
 * 1970-01-01 UTC, so no database or driver can shift them by a time zone.
 *
 * <p>{@link #transition} is one {@code UPDATE ... WHERE id = ? AND status = ? AND version = ?}. Only one
 * {@code PENDING} request per order is possible: {@code pending_order_id} holds the order ID while a
 * request is {@code PENDING}, and has a unique index.
 */
public final class JdbcPaymentStore implements PaymentStore {

    private static final String COLUMNS = "id, order_id, payee_id, amount, currency, reference, note,"
            + " gateway_qr_id, gateway_qr_content, gateway_qr_image_url, gateway_qr_closes_at,"
            + " status, created_at, expires_at, paid_at,"
            + " confirmation_source, confirmation_external_id, confirmation_note, review_count,"
            + " notified_at, pending_events, notify_attempts, next_notify_at, pending_order_id, version";

    private static final String SELECT = "SELECT " + COLUMNS + " FROM qr_ivo_payment ";

    private static final String INSERT = "INSERT INTO qr_ivo_payment (" + COLUMNS + ")"
            + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

    /** Every column but the ID, which comes last as a condition. */
    private static final String UPDATE = "UPDATE qr_ivo_payment SET order_id = ?, payee_id = ?, amount = ?,"
            + " currency = ?, reference = ?, note = ?, gateway_qr_id = ?, gateway_qr_content = ?,"
            + " gateway_qr_image_url = ?, gateway_qr_closes_at = ?, status = ?, created_at = ?, expires_at = ?,"
            + " paid_at = ?, confirmation_source = ?, confirmation_external_id = ?, confirmation_note = ?,"
            + " review_count = ?, notified_at = ?, pending_events = ?, notify_attempts = ?, next_notify_at = ?,"
            + " pending_order_id = ?, version = ? WHERE id = ? AND status = ? AND version = ?";

    private static final String INSERT_REVIEW = "INSERT INTO qr_ivo_payment_review"
            + " (payment_id, position, reason, source, external_id, paid_amount, recorded_at)"
            + " VALUES (?, ?, ?, ?, ?, ?, ?)";

    private final DataSource dataSource;

    /**
     * Creates a store.
     *
     * @param dataSource the database with the qr-ivo tables
     */
    public JdbcPaymentStore(DataSource dataSource) {
        this.dataSource = Objects.requireNonNull(dataSource, "dataSource");
    }

    @Override
    public boolean save(PaymentRequest request) {
        Objects.requireNonNull(request, "request");
        try {
            return inTransaction(c -> {
                try (PreparedStatement insert = c.prepareStatement(INSERT)) {
                    insert.setString(1, request.id());
                    bindFields(insert, 2, request);
                    insert.executeUpdate();
                }
                insertReviews(c, request, 0);
                return true;
            });
        } catch (StoreFailure e) {
            if (isConstraintViolation(e.getCause())) {
                return false;       // ID, reference or the order's PENDING request is taken
            }
            throw e;
        }
    }

    @Override
    public Optional<PaymentRequest> findById(String id) {
        return one("WHERE id = ?", id);
    }

    @Override
    public Optional<PaymentRequest> findByReference(String reference) {
        return one("WHERE reference = ?", reference);
    }

    @Override
    public List<PaymentRequest> findByOrderId(String orderId) {
        return list("WHERE order_id = ? ORDER BY created_at, id", ps -> ps.setString(1, orderId));
    }

    @Override
    public List<PaymentRequest> findPendingExpiredBefore(Instant instant) {
        return list("WHERE status = 'PENDING' AND expires_at < ?", ps -> ps.setLong(1, millis(instant)));
    }

    @Override
    public List<PaymentRequest> findNotificationsDue(Instant instant) {
        return list("WHERE next_notify_at IS NOT NULL AND next_notify_at <= ?",
                ps -> ps.setLong(1, millis(instant)));
    }

    @Override
    public List<PaymentRequest> findPendingWithGatewayQr() {
        return list("WHERE status = 'PENDING' AND gateway_qr_id IS NOT NULL", ps -> { });
    }

    /**
     * {@inheritDoc}
     *
     * <p>New reviews are inserted in the same transaction, and only if the {@code UPDATE} changed a row.
     *
     * @throws QrIvoException if {@code updated} is another payment, skips a version, drops a review, or
     *                        makes a move that {@link PaymentStatus} forbids
     */
    @Override
    public boolean transition(String id, PaymentStatus expectedStatus, long expectedVersion,
                              PaymentRequest updated) {
        if (!updated.id().equals(id) || updated.version() != expectedVersion + 1) {
            throw new QrIvoException("The updated payment must have the same ID and the next version");
        }
        if (updated.status() != expectedStatus && !expectedStatus.canBecome(updated.status())) {
            throw new QrIvoException("A payment that is " + expectedStatus + " can't become " + updated.status());
        }
        return inTransaction(c -> {
            try (PreparedStatement update = c.prepareStatement(UPDATE)) {
                int next = bindFields(update, 1, updated);
                update.setString(next, id);
                update.setString(next + 1, expectedStatus.name());
                update.setLong(next + 2, expectedVersion);
                if (update.executeUpdate() != 1) {
                    return false;
                }
            }
            // The row is locked by the UPDATE, so nobody else adds reviews meanwhile.
            int stored = reviewRows(c, id);
            if (stored > updated.reviews().size()) {
                throw new QrIvoException("Reviews can only be added, never removed");
            }
            insertReviews(c, updated, stored);
            return true;
        });
    }

    // ---------- writing ----------

    /** Binds every column except the ID, from {@code first} on. Returns the next index. */
    private static int bindFields(PreparedStatement ps, int first, PaymentRequest p) throws SQLException {
        int i = first;
        ps.setString(i++, p.orderId());
        ps.setString(i++, p.payeeId());
        ps.setBigDecimal(i++, p.amount());
        ps.setString(i++, p.currency());
        ps.setString(i++, p.reference());
        ps.setString(i++, p.note());
        GatewayQr qr = p.gatewayQr();
        ps.setString(i++, qr == null ? null : qr.id());
        ps.setString(i++, qr == null ? null : qr.content());
        ps.setString(i++, qr == null ? null : qr.imageUrl());
        setMillis(ps, i++, qr == null ? null : qr.closesAt());
        ps.setString(i++, p.status().name());
        setMillis(ps, i++, p.createdAt());
        setMillis(ps, i++, p.expiresAt());
        setMillis(ps, i++, p.paidAt());
        PaymentConfirmation confirmation = p.confirmation();
        ps.setString(i++, confirmation == null ? null : confirmation.source().name());
        ps.setString(i++, confirmation == null ? null : confirmation.externalId());
        ps.setString(i++, confirmation == null ? null : confirmation.note());
        ps.setInt(i++, p.reviews().size());
        setMillis(ps, i++, p.notifiedAt());
        PendingNotification pending = p.pendingNotification();
        ps.setString(i++, pending == null ? null : events(pending.events()));
        if (pending == null) {
            ps.setNull(i++, Types.INTEGER);
        } else {
            ps.setInt(i++, pending.attempts());
        }
        setMillis(ps, i++, pending == null ? null : pending.nextAttemptAt());
        ps.setString(i++, p.status() == PaymentStatus.PENDING ? p.orderId() : null);
        ps.setLong(i++, p.version());
        return i;
    }

    private static void insertReviews(Connection c, PaymentRequest p, int from) throws SQLException {
        if (from >= p.reviews().size()) {
            return;
        }
        try (PreparedStatement insert = c.prepareStatement(INSERT_REVIEW)) {
            for (int position = from; position < p.reviews().size(); position++) {
                PaymentReview review = p.reviews().get(position);
                insert.setString(1, p.id());
                insert.setInt(2, position);
                insert.setString(3, review.reason().name());
                insert.setString(4, review.source().name());
                insert.setString(5, review.externalId());
                insert.setBigDecimal(6, review.paidAmount());
                insert.setLong(7, millis(review.recordedAt()));
                insert.addBatch();
            }
            insert.executeBatch();
        }
    }

    private static int reviewRows(Connection c, String id) throws SQLException {
        try (PreparedStatement count = c.prepareStatement(
                "SELECT COUNT(*) FROM qr_ivo_payment_review WHERE payment_id = ?")) {
            count.setString(1, id);
            try (ResultSet rs = count.executeQuery()) {
                rs.next();
                return rs.getInt(1);
            }
        }
    }

    /** Always in the same order, so equal sets are stored as equal text. */
    private static String events(Set<PaymentEvent> events) {
        return EnumSet.copyOf(events).stream().map(Enum::name).collect(Collectors.joining(","));
    }

    // ---------- reading ----------

    private Optional<PaymentRequest> one(String where, String value) {
        if (value == null) {
            return Optional.empty();
        }
        List<PaymentRequest> found = list(where, ps -> ps.setString(1, value));
        return found.isEmpty() ? Optional.empty() : Optional.of(found.get(0));
    }

    private List<PaymentRequest> list(String where, Binder binder) {
        return inTransaction(c -> {
            List<PaymentRequest> result = new ArrayList<>();
            try (PreparedStatement query = c.prepareStatement(SELECT + where)) {
                binder.bind(query);
                try (ResultSet rs = query.executeQuery()) {
                    while (rs.next()) {
                        result.add(read(c, rs));
                    }
                }
            }
            return List.copyOf(result);
        });
    }

    private static PaymentRequest read(Connection c, ResultSet rs) throws SQLException {
        String id = rs.getString("id");
        String qrId = rs.getString("gateway_qr_id");
        GatewayQr qr = qrId == null ? null : new GatewayQr(qrId, rs.getString("gateway_qr_content"),
                rs.getString("gateway_qr_image_url"), instant(rs, "gateway_qr_closes_at"));
        String source = rs.getString("confirmation_source");
        PaymentConfirmation confirmation = source == null ? null : new PaymentConfirmation(
                PaymentSource.valueOf(source), rs.getString("confirmation_external_id"),
                rs.getString("confirmation_note"));
        String events = rs.getString("pending_events");
        PendingNotification pending = events == null ? null : new PendingNotification(
                parseEvents(events), rs.getInt("notify_attempts"), instant(rs, "next_notify_at"));
        // review_count was written together with the reviews, so these rows are complete and committed.
        List<PaymentReview> reviews = reviews(c, id, rs.getInt("review_count"));
        return new PaymentRequest(id, rs.getString("order_id"), rs.getString("payee_id"),
                rs.getBigDecimal("amount"), rs.getString("currency"), rs.getString("reference"),
                rs.getString("note"), qr, PaymentStatus.valueOf(rs.getString("status")),
                instant(rs, "created_at"), instant(rs, "expires_at"), instant(rs, "paid_at"), confirmation,
                reviews, instant(rs, "notified_at"), pending, rs.getLong("version"));
    }

    private static List<PaymentReview> reviews(Connection c, String id, int count) throws SQLException {
        if (count == 0) {
            return List.of();
        }
        List<PaymentReview> reviews = new ArrayList<>(count);
        try (PreparedStatement query = c.prepareStatement("SELECT reason, source, external_id, paid_amount,"
                + " recorded_at FROM qr_ivo_payment_review WHERE payment_id = ? AND position < ? ORDER BY position")) {
            query.setString(1, id);
            query.setInt(2, count);
            try (ResultSet rs = query.executeQuery()) {
                while (rs.next()) {
                    reviews.add(new PaymentReview(PaymentReview.Reason.valueOf(rs.getString("reason")),
                            PaymentSource.valueOf(rs.getString("source")), rs.getString("external_id"),
                            rs.getBigDecimal("paid_amount"), instant(rs, "recorded_at")));
                }
            }
        }
        if (reviews.size() != count) {
            throw new IllegalStateException("Payment " + id + " should have " + count + " reviews, but "
                    + reviews.size() + " are stored");
        }
        return reviews;
    }

    private static Set<PaymentEvent> parseEvents(String text) {
        Set<PaymentEvent> events = EnumSet.noneOf(PaymentEvent.class);
        for (String name : text.split(",")) {
            if (!name.isBlank()) {
                events.add(PaymentEvent.valueOf(name.trim()));
            }
        }
        return events;
    }

    // ---------- helpers ----------

    /** Instant.MAX and MIN don't fit in milliseconds; they mean "all" and "none". */
    private static long millis(Instant instant) {
        try {
            return instant.toEpochMilli();
        } catch (ArithmeticException e) {
            return instant.isBefore(Instant.EPOCH) ? Long.MIN_VALUE : Long.MAX_VALUE;
        }
    }

    private static void setMillis(PreparedStatement ps, int index, Instant instant) throws SQLException {
        if (instant == null) {
            ps.setNull(index, Types.BIGINT);
        } else {
            ps.setLong(index, millis(instant));
        }
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : Instant.ofEpochMilli(value);
    }

    /** SQLSTATE class 23: a unique key, primary key or other constraint stopped the change. */
    private static boolean isConstraintViolation(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof SQLException sql) {
                for (SQLException s = sql; s != null; s = s.getNextException()) {
                    if (s.getSQLState() != null && s.getSQLState().startsWith("23")) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private <T> T inTransaction(Work<T> work) {
        try (Connection c = dataSource.getConnection()) {
            boolean autoCommit = c.getAutoCommit();
            c.setAutoCommit(false);
            try {
                T result = work.run(c);
                c.commit();
                return result;
            } catch (SQLException | RuntimeException e) {
                c.rollback();
                throw e;
            } finally {
                c.setAutoCommit(autoCommit);
            }
        } catch (SQLException e) {
            throw new StoreFailure(e);
        }
    }

    @FunctionalInterface
    private interface Work<T> {
        T run(Connection c) throws SQLException;
    }

    @FunctionalInterface
    private interface Binder {
        void bind(PreparedStatement ps) throws SQLException;
    }

    /** A database error. Only its class and SQLSTATE are in the message, never stored values. */
    private static final class StoreFailure extends IllegalStateException {
        StoreFailure(SQLException e) {
            super("qr-ivo payment store: database error, SQLSTATE " + e.getSQLState(), e);
        }
    }
}
