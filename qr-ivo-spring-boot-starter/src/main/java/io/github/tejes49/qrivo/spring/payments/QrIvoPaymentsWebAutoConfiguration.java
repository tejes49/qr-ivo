package io.github.tejes49.qrivo.spring.payments;

import io.github.tejes49.qrivo.core.QrOptions;
import io.github.tejes49.qrivo.payments.PaymentService;
import io.github.tejes49.qrivo.payments.PaymentStore;
import io.github.tejes49.qrivo.razorpay.RazorpayWebhookHandler;
import io.github.tejes49.qrivo.spring.QrIvo;
import io.github.tejes49.qrivo.spring.QrIvoProperties;
import io.github.tejes49.qrivo.spring.QrIvoWebAutoConfiguration;
import io.github.tejes49.qrivo.spring.web.QrIvoPaymentsController;
import io.github.tejes49.qrivo.spring.web.QrIvoRazorpayWebhookController;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

/**
 * Adds the payment endpoints in servlet web apps: {@code GET {base-path}/payments/{id}/qr} and
 * {@code /status}, and with Razorpay {@code POST {base-path}/webhooks/razorpay}.
 *
 * <p>Active only when the {@link PaymentService} bean exists (see {@link QrIvoPaymentsAutoConfiguration}),
 * Spring MVC is present and {@code qr-ivo.web.enabled} is not {@code false}. Define your own controller bean
 * of either type to replace it.
 */
@AutoConfiguration(after = {QrIvoPaymentsAutoConfiguration.class, QrIvoWebAutoConfiguration.class})
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnClass(name = {"org.springframework.web.servlet.DispatcherServlet",
        QrIvoPaymentsAutoConfiguration.PAYMENT_SERVICE})
@ConditionalOnProperty(prefix = "qr-ivo.web", name = "enabled", matchIfMissing = true)
@ConditionalOnBean(type = QrIvoPaymentsAutoConfiguration.PAYMENT_SERVICE)
@EnableConfigurationProperties(QrIvoProperties.class)
public class QrIvoPaymentsWebAutoConfiguration {

    static final String WEBHOOK_HANDLER = "io.github.tejes49.qrivo.razorpay.RazorpayWebhookHandler";

    /** Creates the web auto-configuration. */
    public QrIvoPaymentsWebAutoConfiguration() {
    }

    /** The payment QR and status endpoints. */
    @Configuration(proxyBeanMethods = false)
    static class PaymentEndpoints {

        @Bean
        @ConditionalOnMissingBean
        QrIvoPaymentsController qrIvoPaymentsController(PaymentService payments, PaymentStore store,
                ObjectProvider<QrIvo> qrIvo, QrIvoProperties properties, ObjectProvider<Clock> clock) {
            QrIvo main = qrIvo.getIfAvailable();
            return new QrIvoPaymentsController(payments, store,
                    main != null ? main.qrOptions() : QrOptions.defaults(), properties.getWeb().getMaxSize(),
                    properties.getRazorpay().isEnabled(), clock.getIfUnique(Clock::systemUTC));
        }
    }

    /** The webhook endpoint, only with Razorpay. */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(name = WEBHOOK_HANDLER)
    @ConditionalOnBean(type = WEBHOOK_HANDLER)
    static class RazorpayWebhook {

        @Bean
        @ConditionalOnMissingBean
        QrIvoRazorpayWebhookController qrIvoRazorpayWebhookController(RazorpayWebhookHandler handler) {
            return new QrIvoRazorpayWebhookController(handler);
        }
    }
}
