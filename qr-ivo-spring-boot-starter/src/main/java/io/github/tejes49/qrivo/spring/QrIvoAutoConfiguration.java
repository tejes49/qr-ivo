package io.github.tejes49.qrivo.spring;

import io.github.tejes49.qrivo.core.UpiLinkBuilder;
import io.github.tejes49.qrivo.core.UpiLinkSigner;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Creates the {@link QrIvo} bean when {@code qr-ivo.payee-vpa} is set.
 *
 * <p>Without a payee UPI ID, qr-ivo stays silent and creates nothing. Define your own
 * {@link QrIvo} bean to replace this one.
 */
@AutoConfiguration
@ConditionalOnClass(UpiLinkBuilder.class)
@ConditionalOnProperty(prefix = "qr-ivo", name = "payee-vpa")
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
     * @return the bean
     */
    @Bean
    @ConditionalOnMissingBean
    public QrIvo qrIvo(QrIvoProperties properties, ObjectProvider<UpiLinkSigner> signer) {
        // getIfAvailable, not getIfUnique: two signers must fail, not silently turn signing off.
        return new QrIvo(properties, signer.getIfAvailable());
    }
}
