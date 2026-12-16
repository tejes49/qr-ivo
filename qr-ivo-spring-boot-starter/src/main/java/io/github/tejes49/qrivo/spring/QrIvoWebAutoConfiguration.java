package io.github.tejes49.qrivo.spring;

import io.github.tejes49.qrivo.spring.web.QrIvoController;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.web.servlet.DispatcherServlet;

/**
 * Adds the {@code /qr-ivo/qr} and {@code /qr-ivo/link} endpoints in servlet web apps.
 *
 * <p>Active only when a {@link QrIvo} bean exists, Spring MVC is present and
 * {@code qr-ivo.web.enabled} is not {@code false}. {@code qr-ivo.web.direct-links.enabled} turns
 * only these two endpoints on or off; unless it is set, they are on without Razorpay and off with
 * it. Define your own {@link QrIvoController} bean to replace the endpoints.
 */
@AutoConfiguration(after = QrIvoAutoConfiguration.class)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnClass(DispatcherServlet.class)
@ConditionalOnProperty(prefix = "qr-ivo.web", name = "enabled", matchIfMissing = true)
@ConditionalOnBean(QrIvo.class)
@EnableConfigurationProperties(QrIvoProperties.class)
public class QrIvoWebAutoConfiguration {

    private static final System.Logger LOG = System.getLogger(QrIvoWebAutoConfiguration.class.getName());

    /** Creates the web auto-configuration. */
    public QrIvoWebAutoConfiguration() {
    }

    /**
     * The REST controller. Fails at startup if {@code qr-ivo.web.max-size} is invalid,
     * and logs a warning if Razorpay is on too.
     *
     * @param qrIvo      the main qr-ivo bean
     * @param properties the bound {@code qr-ivo.*} properties
     * @return the controller
     */
    @Bean
    @ConditionalOnMissingBean
    @Conditional(OnDirectLinksCondition.class)
    public QrIvoController qrIvoController(QrIvo qrIvo, QrIvoProperties properties) {
        if (properties.getRazorpay().isEnabled()) {
            String basePath = properties.getWeb().getBasePath();
            LOG.log(System.Logger.Level.WARNING, "qr-ivo.web.direct-links.enabled is true together with Razorpay: "
                    + "payments made through " + basePath + "/qr and " + basePath + "/link go straight to the UPI ID, "
                    + "so Razorpay never reports them and qr-ivo never confirms them. Show customers "
                    + basePath + "/payments/{id}/qr instead, or remove the property.");
        }
        return new QrIvoController(qrIvo, properties.getWeb().getMaxSize(),
                properties.getWeb().getAllowedPayees());
    }
}
