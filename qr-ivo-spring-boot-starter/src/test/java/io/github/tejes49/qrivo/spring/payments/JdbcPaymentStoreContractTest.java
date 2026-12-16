package io.github.tejes49.qrivo.spring.payments;

import io.github.tejes49.qrivo.payments.PaymentRequest;
import io.github.tejes49.qrivo.payments.PaymentStatus;
import io.github.tejes49.qrivo.payments.PaymentStore;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

import static io.github.tejes49.qrivo.spring.payments.TestSupport.next;
import static io.github.tejes49.qrivo.spring.payments.TestSupport.pending;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The JDBC store against the shared contract, on H2 with each schema file. H2's PostgreSQL and MySQL modes
 * only imitate those databases: they show that the files and the SQL are accepted, not that a real server
 * behaves the same.
 */
class JdbcPaymentStoreContractTest {

    @Nested
    class H2 extends PaymentStoreContract {
        private final DataSource dataSource = TestSupport.h2(null, "schema-h2.sql");

        @Override
        PaymentStore newStore() {
            return new JdbcPaymentStore(dataSource);
        }

        @Test
        void storesTheOrderAsPendingOrderIdOnlyWhilePending() throws SQLException {
            PaymentRequest request = pending("id1", "ORD1", "REF1");
            store.save(request);
            assertThat(pendingOrderId("id1")).isEqualTo("ORD1");
            store.transition("id1", PaymentStatus.PENDING, 0, next(request, PaymentStatus.CANCELLED, null));
            assertThat(pendingOrderId("id1")).isNull();
        }

        @Test
        void storesTimesAsMillisecondsSince1970() throws SQLException {
            store.save(pending("id1", "ORD1", "REF1"));
            try (Connection c = dataSource.getConnection();
                 PreparedStatement ps = c.prepareStatement("SELECT created_at FROM qr_ivo_payment WHERE id = 'id1'");
                 ResultSet rs = ps.executeQuery()) {
                rs.next();
                assertThat(rs.getLong(1)).isEqualTo(TestSupport.T0.toEpochMilli());
            }
        }

        private String pendingOrderId(String id) throws SQLException {
            try (Connection c = dataSource.getConnection();
                 PreparedStatement ps = c.prepareStatement("SELECT pending_order_id FROM qr_ivo_payment WHERE id = ?")) {
                ps.setString(1, id);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    return rs.getString(1);
                }
            }
        }
    }

    @Nested
    class H2AsPostgreSql extends PaymentStoreContract {
        @Override
        PaymentStore newStore() {
            return new JdbcPaymentStore(TestSupport.h2("PostgreSQL", "schema-postgresql.sql"));
        }
    }

    @Nested
    class H2AsMySql extends PaymentStoreContract {
        @Override
        PaymentStore newStore() {
            return new JdbcPaymentStore(TestSupport.h2("MySQL", "schema-mysql.sql"));
        }
    }
}
