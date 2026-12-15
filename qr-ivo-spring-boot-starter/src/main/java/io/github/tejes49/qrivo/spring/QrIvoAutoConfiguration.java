package io.github.tejes49.qrivo.spring;

import io.github.tejes49.qrivo.core.PayeeRegistry;
import io.github.tejes49.qrivo.core.UpiLinkBuilder;
import io.github.tejes49.qrivo.core.UpiLinkSigner;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Lazy;

/**
 * Creates the {@link QrIvo} bean when {@code qr-ivo.payee-vpa}, {@code qr-ivo.payees} or
 * {@code qr-ivo.default-payee} is set.
 *
 * <p>Without a configured payee, qr-ivo stays silent and creates nothing. Define your own
 * {@link QrIvo} bean to replace this one.
 */
@AutoConfiguration
@ConditionalOnClass(UpiLinkBuilder.class)
@Conditional(OnPayeeConfiguredCondition.class)
@EnableConfigurationProperties(QrIvoProperties.class)
public class QrIvoAutoConfiguration {

    /** Creates the auto-configuration. */
    public QrIvoAutoConfiguration() {
    }

    /**
     * Signs links with the RSA key in {@code qr-ivo.signing.private-key-location}. Fails at startup
     * if the key can't be read. Define your own {@link UpiLinkSigner} bean to replace it.
     *
     * @param properties the bound {@code qr-ivo.*} properties
     * @return the signer
     */
    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnProperty(prefix = "qr-ivo.signing", name = "private-key-location")
    public UpiLinkSigner qrIvoLinkSigner(QrIvoProperties properties) {
        return SigningKeyLoader.load(properties.getSigning().getPrivateKeyLocation());
    }

    /**
     * The main qr-ivo bean. Fails at startup if the {@code qr-ivo.*} config is invalid.
     *
     * @param properties the bound {@code qr-ivo.*} properties
     * @param signer     the {@link UpiLinkSigner} bean, if there is one; otherwise links are unsigned
     * @param registry   the {@link PayeeRegistry} bean
     * @return the bean
     */
    @Bean
    @ConditionalOnMissingBean
    public QrIvo qrIvo(QrIvoProperties properties, ObjectProvider<UpiLinkSigner> signer,
            ObjectProvider<PayeeRegistry> registry) {
        // getIfAvailable, not getIfUnique: two signers must fail, not silently turn signing off.
        return new QrIvo(properties, signer.getIfAvailable(), () -> registry.getIfAvailable());
    }

    /**
     * Looks payees up in {@code qr-ivo.payees}. Define your own {@link PayeeRegistry} bean to replace
     * it, e.g. to load sellers from your database. Lazy, so it never fails an app that replaced the
     * {@link QrIvo} bean.
     *
     * @param properties the bound {@code qr-ivo.*} properties
     * @return the registry
     */
    @Bean
    @Lazy
    @ConditionalOnMissingBean
    public PayeeRegistry qrIvoPayeeRegistry(QrIvoProperties properties) {
        return new ConfigPayeeRegistry(properties);
    }
}
