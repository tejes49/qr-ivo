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
import org.springframework.web.servlet.DispatcherServlet;

/**
 * Adds the {@code /qr-ivo/qr} and {@code /qr-ivo/link} endpoints in servlet web apps.
 *
 * <p>Active only when a {@link QrIvo} bean exists, Spring MVC is present and
 * {@code qr-ivo.web.enabled} is not {@code false}. Define your own
 * {@link QrIvoController} bean to replace the endpoints.
 */
@AutoConfiguration(after = QrIvoAutoConfiguration.class)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnClass(DispatcherServlet.class)
@ConditionalOnProperty(prefix = "qr-ivo.web", name = "enabled", matchIfMissing = true)
@ConditionalOnBean(QrIvo.class)
@EnableConfigurationProperties(QrIvoProperties.class)
public class QrIvoWebAutoConfiguration {

    /** Creates the web auto-configuration. */
    public QrIvoWebAutoConfiguration() {
    }

    /**
     * The REST controller. Fails at startup if {@code qr-ivo.web.max-size} is invalid.
     *
     * @param qrIvo      the main qr-ivo bean
     * @param properties the bound {@code qr-ivo.*} properties
     * @return the controller
     */
    @Bean
    @ConditionalOnMissingBean
    public QrIvoController qrIvoController(QrIvo qrIvo, QrIvoProperties properties) {
        return new QrIvoController(qrIvo, properties.getWeb().getMaxSize(),
                properties.getWeb().getAllowedPayees());
    }
}
