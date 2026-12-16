package io.github.tejes49.qrivo.spring.payments;

import io.github.tejes49.qrivo.core.PayeeRegistry;
import io.github.tejes49.qrivo.core.QrIvoException;
import io.github.tejes49.qrivo.core.UpiLinkSigner;
import io.github.tejes49.qrivo.payments.InMemoryPaymentStore;
import io.github.tejes49.qrivo.payments.PaymentRequest;
import io.github.tejes49.qrivo.payments.PaymentService;
import io.github.tejes49.qrivo.payments.PaymentStore;
import io.github.tejes49.qrivo.payments.ReferenceGenerator;
import io.github.tejes49.qrivo.payments.StatementReconciler;
import io.github.tejes49.qrivo.razorpay.RazorpayClient;
import io.github.tejes49.qrivo.razorpay.RazorpayGateway;
import io.github.tejes49.qrivo.razorpay.RazorpayWebhookHandler;
import io.github.tejes49.qrivo.razorpay.RazorpayWebhookVerifier;
import io.github.tejes49.qrivo.spring.QrIvo;
import io.github.tejes49.qrivo.spring.QrIvoAutoConfiguration;
import io.github.tejes49.qrivo.spring.QrIvoProperties;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.AnyNestedCondition;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ResourceLoader;
import org.springframework.util.ClassUtils;

import javax.sql.DataSource;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * Wires payment tracking ({@code qr-ivo.payments.*}) and Razorpay ({@code qr-ivo.razorpay.*}). Both are off
 * by default, and need the optional {@code qr-ivo-payments} and {@code qr-ivo-razorpay} dependencies, so an
 * app that only makes QR codes is not changed at all.
 *
 * <p>With {@code qr-ivo.payments.enabled=true}: {@link PaymentService}, {@link ReferenceGenerator}, a
 * {@link PaymentStore} (memory or JDBC), {@link StatementReconciler} and {@link QrIvoPaymentScheduler}.
 * Listeners are Spring events: {@link QrIvoPaymentPaidEvent}, {@link QrIvoPaymentExpiredEvent} and
 * {@link QrIvoPaymentNeedsReviewEvent}. With {@code qr-ivo.razorpay.enabled=true} too:
 * {@link RazorpayClient}, {@link RazorpayGateway} and {@link RazorpayWebhookHandler}. Define your own bean
 * of any of these types to replace ours.
 *
 * <p>Bad settings stop the application at startup, with every problem named by its property. Secrets are
 * never part of a message.
 */
@AutoConfiguration(after = QrIvoAutoConfiguration.class, afterName = {
        "org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration",
        "org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration"})
@Conditional(QrIvoPaymentsAutoConfiguration.OnPaymentsOrRazorpay.class)
@EnableConfigurationProperties(QrIvoProperties.class)
public class QrIvoPaymentsAutoConfiguration {

    static final String PAYMENT_SERVICE = "io.github.tejes49.qrivo.payments.PaymentService";
    static final String RAZORPAY_GATEWAY = "io.github.tejes49.qrivo.razorpay.RazorpayGateway";

    private static final Duration MIN_CLOSE_BY = Duration.ofMinutes(3);
    private static final Duration MIN_POLL_INTERVAL = Duration.ofSeconds(10);

    /**
     * Checks the settings that need no bean, so the application stops at startup if they are wrong.
     *
     * @param properties     the bound {@code qr-ivo.*} properties
     * @param resourceLoader gives the application's class loader, to see which qr-ivo modules are present
     * @throws QrIvoException naming every bad property
     */
    public QrIvoPaymentsAutoConfiguration(QrIvoProperties properties, ResourceLoader resourceLoader) {
        checkSettings(properties, resourceLoader.getClassLoader());
    }

    /**
     * The checks that need no bean. Run by every configuration class here, because Spring may create the
     * nested ones first.
     */
    static void checkSettings(QrIvoProperties properties, ClassLoader loader) {
        List<String> errors = new ArrayList<>();
        QrIvoProperties.Payments payments = properties.getPayments();
        QrIvoProperties.Razorpay razorpay = properties.getRazorpay();
        if (payments.isEnabled() && !ClassUtils.isPresent(PAYMENT_SERVICE, loader)) {
            errors.add("qr-ivo.payments.enabled is true, but qr-ivo-payments is missing;"
                    + " add the dependency io.github.tejes49:qr-ivo-payments");
        }
        if (razorpay.isEnabled()) {
            if (!payments.isEnabled()) {
                errors.add("qr-ivo.razorpay.enabled is true, which needs qr-ivo.payments.enabled=true");
            }
            if (!ClassUtils.isPresent(RAZORPAY_GATEWAY, loader)) {
                errors.add("qr-ivo.razorpay.enabled is true, but qr-ivo-razorpay is missing;"
                        + " add the dependency io.github.tejes49:qr-ivo-razorpay");
            }
            requireSecret(errors, "key-id", razorpay.getKeyId());
            requireSecret(errors, "key-secret", razorpay.getKeySecret());
            requireSecret(errors, "webhook-secret", razorpay.getWebhookSecret());
            Duration closeBy = razorpay.getCloseBy();
            Duration expiry = payments.getExpiry();
            if (closeBy == null || closeBy.compareTo(MIN_CLOSE_BY) < 0
                    || closeBy.compareTo(RazorpayLimits.MAX_CLOSE_BY) > 0) {
                errors.add("qr-ivo.razorpay.close-by: is " + closeBy + "; expected 3 minutes to 2 hours");
            } else if (expiry != null && expiry.compareTo(closeBy) <= 0) {
                errors.add("qr-ivo.payments.expiry (" + expiry + ") must be longer than qr-ivo.razorpay.close-by ("
                        + closeBy + "): a payment in the QR code's last second is reported a moment later, and the"
                        + " request must still be PENDING then. The defaults are 35 and 30 minutes");
            }
            Duration poll = razorpay.getPollInterval();
            if (poll == null || poll.compareTo(MIN_POLL_INTERVAL) < 0) {
                errors.add("qr-ivo.razorpay.poll-interval: is " + poll + "; expected at least 10 seconds");
            }
        }
        if (!errors.isEmpty()) {
            throw new QrIvoException("Invalid qr-ivo configuration", errors);
        }
    }

    /** Names the property, never the value. */
    private static void requireSecret(List<String> errors, String name, String value) {
        if (value == null || value.isBlank()) {
            errors.add("qr-ivo.razorpay." + name + ": must be set, e.g. from an environment variable;"
                    + " never put it in a committed file");
        }
    }

    /** Kept here, so the check above needs no Razorpay class. Same value as {@code RazorpayGateway.MAX_CLOSE_BY}. */
    static final class RazorpayLimits {
        static final Duration MAX_CLOSE_BY = Duration.ofHours(2);

        private RazorpayLimits() {
        }
    }

    /** {@code qr-ivo.payments.enabled} or {@code qr-ivo.razorpay.enabled} is {@code true}. */
    static final class OnPaymentsOrRazorpay extends AnyNestedCondition {

        OnPaymentsOrRazorpay() {
            super(ConfigurationPhase.PARSE_CONFIGURATION);
        }

        @ConditionalOnProperty(prefix = "qr-ivo.payments", name = "enabled", havingValue = "true")
        static final class Payments {
        }

        @ConditionalOnProperty(prefix = "qr-ivo.razorpay", name = "enabled", havingValue = "true")
        static final class Razorpay {
        }
    }

    /** The payment beans. Loaded only if qr-ivo-payments is present. */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(name = PAYMENT_SERVICE)
    @ConditionalOnProperty(prefix = "qr-ivo.payments", name = "enabled", havingValue = "true")
    static class PaymentsConfiguration {

        PaymentsConfiguration(QrIvoProperties properties, ResourceLoader resourceLoader) {
            checkSettings(properties, resourceLoader.getClassLoader());
        }

        @Bean
        @ConditionalOnMissingBean
        ReferenceGenerator qrIvoReferenceGenerator(QrIvoProperties properties) {
            try {
                return new ReferenceGenerator(properties.getPayments().getReferencePrefix());
            } catch (QrIvoException e) {
                throw invalid("qr-ivo.payments.reference-prefix", e);
            }
        }

        @Bean
        @ConditionalOnMissingBean
        PaymentStore qrIvoPaymentStore(QrIvoProperties properties, ObjectProvider<DataSource> dataSource) {
            if (properties.getPayments().getStore() == QrIvoProperties.StoreType.JDBC) {
                DataSource found = dataSource.getIfAvailable();
                if (found == null) {
                    throw new QrIvoException("Invalid qr-ivo configuration", List.of(
                            "qr-ivo.payments.store: jdbc needs a DataSource bean, e.g. from"
                                    + " spring-boot-starter-jdbc and spring.datasource.*"));
                }
                return new JdbcPaymentStore(found);
            }
            return new InMemoryPaymentStore();
        }

        @Bean
        @ConditionalOnMissingBean
        PaymentService qrIvoPaymentService(QrIvoProperties properties, PaymentStore store,
                ObjectProvider<PayeeRegistry> payees, ObjectProvider<QrIvo> qrIvo,
                ObjectProvider<UpiLinkSigner> signer, ReferenceGenerator references,
                ApplicationEventPublisher publisher, ObjectProvider<Clock> clock) {
            PayeeRegistry registry = payees.getIfAvailable();
            QrIvo main = qrIvo.getIfAvailable();
            if (registry == null || main == null) {
                throw new QrIvoException("Invalid qr-ivo configuration", List.of(
                        "qr-ivo.payments.enabled is true, which needs a payee:"
                                + " set qr-ivo.payee-vpa and qr-ivo.payee-name, or qr-ivo.payees"));
            }
            try {
                return PaymentService.builder(store, registry)
                        .references(references)
                        .limits(main.limits())
                        .signer(signer.getIfAvailable())
                        .expiry(properties.getPayments().getExpiry())
                        .clock(clock.getIfUnique(Clock::systemUTC))
                        .listener(new SpringEventPaymentListener(publisher))
                        .build();
            } catch (QrIvoException e) {
                throw invalid("qr-ivo.payments", e);
            } catch (NullPointerException e) {
                throw new QrIvoException("Invalid qr-ivo configuration",
                        List.of("qr-ivo.payments.expiry: must be set, e.g. 35m"));
            }
        }

        @Bean
        @ConditionalOnMissingBean
        StatementReconciler qrIvoStatementReconciler(PaymentService payments) {
            return new StatementReconciler(payments);
        }

        @Bean
        @ConditionalOnMissingBean
        QrIvoPaymentScheduler qrIvoPaymentScheduler(QrIvoProperties properties, PaymentService payments,
                PaymentStore store, ObjectProvider<QrIvoPaymentGateway> gateway, ObjectProvider<Clock> clock) {
            Duration poll = properties.getRazorpay().getPollInterval();
            return new QrIvoPaymentScheduler(payments, store, gateway.getIfAvailable(),
                    clock.getIfUnique(Clock::systemUTC), poll != null ? poll : Duration.ofMinutes(2),
                    properties.getPayments().isSchedulerEnabled());
        }

        private static QrIvoException invalid(String property, QrIvoException e) {
            List<String> errors = new ArrayList<>();
            e.getErrors().forEach(message -> errors.add(property + ": " + message));
            return new QrIvoException("Invalid qr-ivo configuration", errors);
        }
    }

    /** The Razorpay beans. Loaded only if qr-ivo-razorpay is present. */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(name = {PAYMENT_SERVICE, RAZORPAY_GATEWAY})
    @ConditionalOnProperty(prefix = "qr-ivo", name = {"payments.enabled", "razorpay.enabled"}, havingValue = "true")
    static class RazorpayConfiguration {

        RazorpayConfiguration(QrIvoProperties properties, ResourceLoader resourceLoader) {
            checkSettings(properties, resourceLoader.getClassLoader());
        }

        @Bean
        @ConditionalOnMissingBean
        RazorpayClient qrIvoRazorpayClient(QrIvoProperties properties) {
            QrIvoProperties.Razorpay razorpay = properties.getRazorpay();
            try {
                return RazorpayClient.builder(razorpay.getKeyId(), razorpay.getKeySecret())
                        .baseUrl(razorpay.getBaseUrl()).build();
            } catch (QrIvoException e) {
                // RazorpayClient's messages never contain a secret.
                throw PaymentsConfiguration.invalid("qr-ivo.razorpay", e);
            }
        }

        @Bean
        @ConditionalOnMissingBean
        RazorpayGateway qrIvoRazorpayGateway(QrIvoProperties properties, RazorpayClient client,
                PaymentService payments, ObjectProvider<Clock> clock) {
            return new RazorpayGateway(client, payments, properties.getRazorpay().getCloseBy(),
                    clock.getIfUnique(Clock::systemUTC));
        }

        @Bean
        @ConditionalOnMissingBean
        RazorpayWebhookHandler qrIvoRazorpayWebhookHandler(QrIvoProperties properties, PaymentStore store,
                PaymentService payments) {
            return new RazorpayWebhookHandler(
                    new RazorpayWebhookVerifier(properties.getRazorpay().getWebhookSecret()), store, payments);
        }

        @Bean
        @ConditionalOnMissingBean
        QrIvoPaymentGateway qrIvoRazorpayPaymentGateway(RazorpayGateway gateway) {
            return new QrIvoPaymentGateway() {
                @Override
                public void checkPayments(PaymentRequest request) {
                    gateway.checkPayments(request);
                }

                @Override
                public void closeQr(PaymentRequest request) {
                    gateway.closeQr(request);
                }
            };
        }
    }
}
