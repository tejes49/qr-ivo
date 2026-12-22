package io.github.tejes49.qrivo.spring.payments;

import io.github.tejes49.qrivo.payments.PaymentRequest;
import io.github.tejes49.qrivo.payments.PaymentStore;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.JdbcDatabaseContainer;
import org.testcontainers.mysql.MySQLContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.concurrent.atomic.AtomicInteger;

import static io.github.tejes49.qrivo.spring.payments.TestSupport.pending;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * The JDBC store against the shared contract, on real PostgreSQL and MySQL servers, with the schema files
 * that the starter ships. Runs only with {@code mvn verify -Pdb-it}, and is skipped if Docker isn't running,
 * unless the environment variable {@code QRIVO_REQUIRE_DOCKER=true} says Docker must be there: then it fails,
 * so a broken CI runner can't skip the database tests without anyone noticing. Each test gets a new, empty
 * database in the same server.
 */
class JdbcPaymentStoreRealDatabaseIT {

    private static final String POSTGRES_IMAGE = "postgres:17-alpine";
    private static final String MYSQL_IMAGE = "mysql:8.4";

    private static PostgreSQLContainer postgres;
    private static MySQLContainer mysql;
    private static final AtomicInteger DATABASES = new AtomicInteger();

    /** Set in CI, where Docker must be available. */
    static final String REQUIRE_DOCKER = "QRIVO_REQUIRE_DOCKER";

    @BeforeAll
    static void startServers() {
        boolean docker = DockerClientFactory.instance().isDockerAvailable();
        if (Boolean.parseBoolean(System.getenv(REQUIRE_DOCKER))) {
            assertThat(docker).as("Docker is not available, but " + REQUIRE_DOCKER + "=true").isTrue();
        }
        assumeTrue(docker, "Docker is not running");
        postgres = new PostgreSQLContainer(POSTGRES_IMAGE);
        mysql = new MySQLContainer(MYSQL_IMAGE).withUsername("root").withPassword("test");
        postgres.start();
        mysql.start();
    }

    @AfterAll
    static void stopServers() {
        if (mysql != null) {
            mysql.stop();
        }
        if (postgres != null) {
            postgres.stop();
        }
    }

    /** Creates a new database in the server, runs the schema file in it, and returns it. */
    private static DataSource freshDatabase(JdbcDatabaseContainer<?> server, String schema) {
        String name = "qrivo" + DATABASES.incrementAndGet();
        try (Connection c = server.createConnection(""); Statement s = c.createStatement()) {
            s.execute("CREATE DATABASE " + name);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
        String url = server.getJdbcUrl().replaceFirst("/" + server.getDatabaseName() + "(?=\\?|$)", "/" + name);
        DriverManagerDataSource dataSource = new DriverManagerDataSource(url, server.getUsername(),
                server.getPassword());
        TestSupport.runScript(dataSource, "/qr-ivo/" + schema);
        return dataSource;
    }

    @Nested
    class PostgreSql extends PaymentStoreContract {
        @Override
        PaymentStore newStore() {
            return new JdbcPaymentStore(freshDatabase(postgres, "schema-postgresql.sql"));
        }

        @Test
        void runsOnARealServer() throws SQLException {
            try (Connection c = postgres.createConnection("")) {
                assertThat(c.getMetaData().getDatabaseProductName()).isEqualTo("PostgreSQL");
            }
        }
    }

    @Nested
    class MySql extends PaymentStoreContract {
        @Override
        PaymentStore newStore() {
            return new JdbcPaymentStore(freshDatabase(mysql, "schema-mysql.sql"));
        }

        @Test
        void runsOnARealServer() throws SQLException {
            try (Connection c = mysql.createConnection("")) {
                assertThat(c.getMetaData().getDatabaseProductName()).isEqualTo("MySQL");
            }
        }

        /** utf8mb4_bin: references differing only in case are different, and notes keep every script. */
        @Test
        void referencesAreCaseSensitiveAndNotesKeepEveryScript() {
            PaymentRequest upper = TestSupport.request("id1", "ORD1", "BKREF1", io.github.tejes49.qrivo.payments
                    .PaymentStatus.PENDING, TestSupport.T0, null, null, java.util.List.of(), null, null,
                    "தமிழ் हिंदी 😀", 0);
            assertThat(store.save(upper)).isTrue();
            assertThat(store.save(pending("id2", "ORD2", "bkref1"))).isTrue();
            assertThat(store.findByReference("bkref1").orElseThrow().id()).isEqualTo("id2");
            PaymentRequest stored = store.findById("id1").orElseThrow();
            assertThat(stored.note()).isEqualTo("தமிழ் हिंदी 😀");
            assertThat(stored.amount()).isEqualByComparingTo(new BigDecimal("499.00"));
        }
    }
}
