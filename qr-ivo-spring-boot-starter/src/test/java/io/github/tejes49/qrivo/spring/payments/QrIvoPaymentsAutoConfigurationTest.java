package io.github.tejes49.qrivo.spring.payments;

import io.github.tejes49.qrivo.core.QrIvoException;
import io.github.tejes49.qrivo.payments.InMemoryPaymentStore;
import io.github.tejes49.qrivo.payments.PaymentRequest;
import io.github.tejes49.qrivo.payments.PaymentService;
import io.github.tejes49.qrivo.payments.PaymentStore;
import io.github.tejes49.qrivo.payments.ReferenceGenerator;
import io.github.tejes49.qrivo.payments.StatementReconciler;
import io.github.tejes49.qrivo.razorpay.RazorpayClient;
import io.github.tejes49.qrivo.razorpay.RazorpayGateway;
import io.github.tejes49.qrivo.razorpay.RazorpayWebhookHandler;
import io.github.tejes49.qrivo.spring.QrIvo;
import io.github.tejes49.qrivo.spring.QrIvoAutoConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.assertj.AssertableApplicationContext;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;

import static io.github.tejes49.qrivo.spring.payments.TestSupport.KEY_ID;
import static io.github.tejes49.qrivo.spring.payments.TestSupport.KEY_SECRET;
import static io.github.tejes49.qrivo.spring.payments.TestSupport.WEBHOOK_SECRET;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class QrIvoPaymentsAutoConfigurationTest {

    /** Hides every optional module, as in an app that only makes QR codes. */
    static final FilteredClassLoader WITHOUT_OPTIONAL_MODULES = new FilteredClassLoader(
            "io.github.tejes49.qrivo.payments.", "io.github.tejes49.qrivo.razorpay.", "org.springframework.jdbc.",
            "org.h2.", "com.google.gson.");

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(QrIvoAutoConfiguration.class,
                    QrIvoPaymentsAutoConfiguration.class))
            .withPropertyValues("qr-ivo.payee-vpa=shop@okaxis", "qr-ivo.payee-name=Test Shop",
                    "qr-ivo.payments.scheduler-enabled=false");

    private static final String[] PAYMENTS = {"qr-ivo.payments.enabled=true"};

    private static final String[] RAZORPAY = {"qr-ivo.payments.enabled=true", "qr-ivo.razorpay.enabled=true",
            "qr-ivo.razorpay.key-id=" + KEY_ID, "qr-ivo.razorpay.key-secret=" + KEY_SECRET,
            "qr-ivo.razorpay.webhook-secret=" + WEBHOOK_SECRET};

    static QrIvoException startupError(AssertableApplicationContext context) {
        assertThat(context).hasFailed();
        Throwable root = context.getStartupFailure();
        while (root.getCause() != null) {
            root = root.getCause();
        }
        assertThat(root).isInstanceOf(QrIvoException.class);
        return (QrIvoException) root;
    }

    /** Every message of the startup failure, including the wrapping ones. */
    static String allMessages(AssertableApplicationContext context) {
        StringBuilder all = new StringBuilder();
        for (Throwable t = context.getStartupFailure(); t != null; t = t.getCause()) {
            all.append(t).append('\n');
        }
        return all.toString();
    }

    static String[] with(String[] base, String... more) {
        List<String> all = new ArrayList<>(List.of(base));
        all.addAll(List.of(more));
        return all.toArray(String[]::new);
    }

    // ---------- 0.2.0-style apps are not changed ----------

    @Test
    void withoutPaymentSettingsNothingIsAdded() {
        runner.run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(QrIvo.class)
                    .doesNotHaveBean(QrIvoPaymentsAutoConfiguration.class)
                    .doesNotHaveBean(PaymentService.class).doesNotHaveBean(PaymentStore.class)
                    .doesNotHaveBean(QrIvoPaymentScheduler.class).doesNotHaveBean(RazorpayGateway.class);
        });
    }

    @Test
    void aQrCodeOnlyAppStartsWithoutPaymentsRazorpayJdbcAndGson() {
        String[] links = new String[2];
        runner.run(context -> links[0] = context.getBean(QrIvo.class).link(new BigDecimal("499"), "Order 1"));
        runner.withClassLoader(WITHOUT_OPTIONAL_MODULES).run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(QrIvo.class)
                    .doesNotHaveBean(QrIvoPaymentsAutoConfiguration.class);
            links[1] = context.getBean(QrIvo.class).link(new BigDecimal("499"), "Order 1");
        });
        assertThat(links[1]).isEqualTo(links[0])
                .isEqualTo("upi://pay?pa=shop@okaxis&pn=Test%20Shop&tn=Order%201&am=499.00&cu=INR");
    }

    @Test
    void paymentsWithoutTheModuleFailNamingTheDependency() {
        runner.withClassLoader(WITHOUT_OPTIONAL_MODULES).withPropertyValues(PAYMENTS).run(context ->
                assertThat(startupError(context).getErrors()).containsExactly(
                        "qr-ivo.payments.enabled is true, but qr-ivo-payments is missing;"
                                + " add the dependency io.github.tejes49:qr-ivo-payments"));
    }

    @Test
    void razorpayWithoutTheModuleFailsNamingTheDependency() {
        runner.withClassLoader(new FilteredClassLoader("io.github.tejes49.qrivo.razorpay."))
                .withPropertyValues(RAZORPAY).run(context ->
                        assertThat(startupError(context).getErrors()).containsExactly(
                                "qr-ivo.razorpay.enabled is true, but qr-ivo-razorpay is missing;"
                                        + " add the dependency io.github.tejes49:qr-ivo-razorpay"));
    }

    @Test
    void razorpayWithoutPaymentsFails() {
        runner.withPropertyValues(RAZORPAY).withPropertyValues("qr-ivo.payments.enabled=false").run(context ->
                assertThat(startupError(context).getErrors()).containsExactly(
                        "qr-ivo.razorpay.enabled is true, which needs qr-ivo.payments.enabled=true"));
    }

    // ---------- payments ----------

    @Test
    void paymentsCreateTheBeansWithTheConfiguredPrefixExpiryAndClock() {
        TestSupport.MutableClock clock = new TestSupport.MutableClock();
        runner.withPropertyValues(PAYMENTS).withPropertyValues("qr-ivo.payments.reference-prefix=BK",
                        "qr-ivo.payments.expiry=10m")
                .withBean(Clock.class, () -> clock)
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(PaymentService.class)
                            .hasSingleBean(ReferenceGenerator.class).hasSingleBean(StatementReconciler.class)
                            .hasSingleBean(QrIvoPaymentScheduler.class)
                            .doesNotHaveBean(RazorpayGateway.class).doesNotHaveBean(RazorpayWebhookHandler.class)
                            .doesNotHaveBean(QrIvoPaymentGateway.class);
                    assertThat(context.getBean(PaymentStore.class)).isInstanceOf(InMemoryPaymentStore.class);
                    PaymentRequest request = context.getBean(PaymentService.class)
                            .create("ORD1", new BigDecimal("499"), "default").request();
                    assertThat(request.reference()).startsWith("BK");
                    assertThat(request.createdAt()).isEqualTo(TestSupport.T0);
                    assertThat(request.expiresAt()).isEqualTo(TestSupport.T0.plusSeconds(600));
                });
    }

    @Test
    void defaultExpiryIs35Minutes() {
        runner.withPropertyValues(PAYMENTS).withBean(Clock.class, TestSupport.MutableClock::new).run(context -> {
            PaymentRequest request = context.getBean(PaymentService.class)
                    .create("ORD1", new BigDecimal("1"), "default").request();
            assertThat(request.expiresAt()).isEqualTo(TestSupport.T0.plusSeconds(35 * 60));
        });
    }

    @Test
    void paymentLinksUseTheConfiguredPayeeAndLimits() {
        runner.withPropertyValues(PAYMENTS).withPropertyValues("qr-ivo.limits.max-amount=100").run(context -> {
            PaymentService payments = context.getBean(PaymentService.class);
            String link = payments.link(payments.create("ORD1", new BigDecimal("99"), "default").request());
            assertThat(link).startsWith("upi://pay?pa=shop@okaxis&pn=Test%20Shop&tr=");
            assertThatThrownBy(() -> payments.create("ORD2", new BigDecimal("101"), "default"))
                    .isInstanceOf(QrIvoException.class).hasMessageContaining("100");
        });
    }

    @Test
    void jdbcStoreUsesTheAppsDataSource() {
        runner.withPropertyValues(PAYMENTS).withPropertyValues("qr-ivo.payments.store=jdbc")
                .withBean(DataSource.class, () -> TestSupport.h2(null, "schema-h2.sql"))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(PaymentStore.class)).isInstanceOf(JdbcPaymentStore.class);
                    PaymentService payments = context.getBean(PaymentService.class);
                    PaymentRequest created = payments.create("ORD1", new BigDecimal("5"), "default").request();
                    assertThat(context.getBean(PaymentStore.class).findById(created.id())).contains(created);
                });
    }

    @Test
    void jdbcStoreWithoutADataSourceFails() {
        runner.withPropertyValues(PAYMENTS).withPropertyValues("qr-ivo.payments.store=jdbc").run(context ->
                assertThat(startupError(context).getErrors()).containsExactly(
                        "qr-ivo.payments.store: jdbc needs a DataSource bean, e.g. from"
                                + " spring-boot-starter-jdbc and spring.datasource.*"));
    }

    @Test
    void anUnknownStoreTypeFailsNamingTheProperty() {
        runner.withPropertyValues(PAYMENTS).withPropertyValues("qr-ivo.payments.store=redis").run(context -> {
            assertThat(context).hasFailed();
            assertThat(allMessages(context)).contains("qr-ivo.payments.store");
        });
    }

    @Test
    void theAppsOwnStoreReplacesOurs() {
        PaymentStore own = new InMemoryPaymentStore();
        runner.withPropertyValues(PAYMENTS).withPropertyValues("qr-ivo.payments.store=jdbc")
                .withBean(PaymentStore.class, () -> own)
                .run(context -> assertThat(context.getBean(PaymentStore.class)).isSameAs(own));
    }

    @Test
    void paymentsWithoutAPayeeFail() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(QrIvoAutoConfiguration.class,
                        QrIvoPaymentsAutoConfiguration.class))
                .withPropertyValues(PAYMENTS)
                .run(context -> assertThat(startupError(context).getErrors()).containsExactly(
                        "qr-ivo.payments.enabled is true, which needs a payee:"
                                + " set qr-ivo.payee-vpa and qr-ivo.payee-name, or qr-ivo.payees"));
    }

    @Test
    void badExpiryAndPrefixFailNamingTheProperty() {
        runner.withPropertyValues(PAYMENTS).withPropertyValues("qr-ivo.payments.reference-prefix=B-K").run(context ->
                assertThat(startupError(context).getErrors()).singleElement().asString()
                        .startsWith("qr-ivo.payments.reference-prefix: "));
        runner.withPropertyValues(PAYMENTS).withPropertyValues("qr-ivo.payments.expiry=0s").run(context ->
                assertThat(startupError(context).getErrors()).singleElement().asString()
                        .startsWith("qr-ivo.payments: Expiry is PT0S"));
    }

    @Test
    void withoutRazorpayAShortExpiryIsFine() {
        runner.withPropertyValues(PAYMENTS).withPropertyValues("qr-ivo.payments.expiry=5m")
                .run(context -> assertThat(context).hasNotFailed());
    }

    @Test
    void schedulerStartsWithTheAppUnlessTurnedOff() {
        runner.withPropertyValues(PAYMENTS).withPropertyValues("qr-ivo.payments.scheduler-enabled=true")
                .run(context -> assertThat(context.getBean(QrIvoPaymentScheduler.class).isRunning()).isTrue());
        runner.withPropertyValues(PAYMENTS)
                .run(context -> assertThat(context.getBean(QrIvoPaymentScheduler.class).isRunning()).isFalse());
    }

    // ---------- Razorpay ----------

    @Test
    void razorpayCreatesItsBeans() {
        runner.withPropertyValues(RAZORPAY).run(context -> assertThat(context).hasNotFailed()
                .hasSingleBean(RazorpayClient.class).hasSingleBean(RazorpayGateway.class)
                .hasSingleBean(RazorpayWebhookHandler.class).hasSingleBean(QrIvoPaymentGateway.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {"key-id", "key-secret", "webhook-secret"})
    void aMissingSecretFailsNamingThePropertyButNotTheOtherValues(String missing) {
        List<String> settings = new ArrayList<>(List.of(RAZORPAY));
        settings.removeIf(s -> s.startsWith("qr-ivo.razorpay." + missing + "="));
        runner.withPropertyValues(settings.toArray(String[]::new)).run(context -> {
            assertThat(startupError(context).getErrors()).containsExactly("qr-ivo.razorpay." + missing
                    + ": must be set, e.g. from an environment variable; never put it in a committed file");
            assertThat(allMessages(context)).doesNotContain(KEY_SECRET).doesNotContain(WEBHOOK_SECRET);
        });
    }

    @Test
    void blankSecretsAllFailTogether() {
        runner.withPropertyValues(RAZORPAY).withPropertyValues("qr-ivo.razorpay.key-id=",
                "qr-ivo.razorpay.key-secret= ", "qr-ivo.razorpay.webhook-secret=").run(context ->
                assertThat(startupError(context).getErrors()).hasSize(3)
                        .allMatch(e -> e.startsWith("qr-ivo.razorpay.") && e.contains("must be set")));
    }

    @Test
    void aMalformedSecretFailsWithoutPrintingIt() {
        String secret = "has a space inside";
        runner.withPropertyValues(RAZORPAY).withPropertyValues("qr-ivo.razorpay.key-secret=" + secret).run(context -> {
            assertThat(startupError(context).getErrors())
                    .containsExactly("qr-ivo.razorpay: Razorpay key secret must be set, without spaces");
            assertThat(allMessages(context)).doesNotContain(secret).doesNotContain(WEBHOOK_SECRET);
        });
    }

    @ParameterizedTest
    @CsvSource({"30m, 30m", "20m, 30m", "1h, 2h"})
    void expiryMustBeLongerThanCloseBy(String expiry, String closeBy) {
        runner.withPropertyValues(RAZORPAY).withPropertyValues("qr-ivo.payments.expiry=" + expiry,
                "qr-ivo.razorpay.close-by=" + closeBy).run(context ->
                assertThat(startupError(context).getErrors()).singleElement().asString()
                        .startsWith("qr-ivo.payments.expiry (")
                        .contains("must be longer than qr-ivo.razorpay.close-by ("));
    }

    @Test
    void expiryJustLongerThanCloseByIsFine() {
        runner.withPropertyValues(RAZORPAY).withPropertyValues("qr-ivo.payments.expiry=31m",
                "qr-ivo.razorpay.close-by=30m").run(context -> assertThat(context).hasNotFailed());
    }

    @ParameterizedTest
    @ValueSource(strings = {"2m", "3h"})
    void closeByOutOfRangeFails(String closeBy) {
        runner.withPropertyValues(RAZORPAY).withPropertyValues("qr-ivo.razorpay.close-by=" + closeBy,
                "qr-ivo.payments.expiry=5h").run(context ->
                assertThat(startupError(context).getErrors()).singleElement().asString()
                        .startsWith("qr-ivo.razorpay.close-by: ").contains("expected 3 minutes to 2 hours"));
    }

    @Test
    void tooShortPollIntervalFails() {
        runner.withPropertyValues(RAZORPAY).withPropertyValues("qr-ivo.razorpay.poll-interval=1s").run(context ->
                assertThat(startupError(context).getErrors()).singleElement().asString()
                        .startsWith("qr-ivo.razorpay.poll-interval: "));
    }

    @Test
    void aPlainHttpRazorpayAddressFails() {
        runner.withPropertyValues(RAZORPAY).withPropertyValues("qr-ivo.razorpay.base-url=http://example.com")
                .run(context -> assertThat(startupError(context).getErrors())
                        .containsExactly("qr-ivo.razorpay: Razorpay base URL must be an https:// address"));
    }

    @Configuration(proxyBeanMethods = false)
    static class OwnGateway {
        @Bean
        RazorpayGateway ownGateway(RazorpayClient client, PaymentService payments) {
            return new RazorpayGateway(client, payments);
        }
    }

    @Test
    void theAppsOwnRazorpayBeansReplaceOurs() {
        runner.withPropertyValues(RAZORPAY).withUserConfiguration(OwnGateway.class).run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(RazorpayGateway.class);
            assertThat(context.getBean(RazorpayGateway.class)).isSameAs(context.getBean("ownGateway"));
        });
    }
}
