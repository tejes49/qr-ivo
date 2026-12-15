package io.github.tejes49.qrivo.core;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.PrivateKey;
import java.security.Signature;
import java.util.Base64;

/**
 * Signs UPI links with an RSA private key: {@code SHA256withRSA} over the UTF-8 bytes of the
 * unsigned link, in Base64. Thread-safe.
 *
 * <p><b>Signing only helps if this key is registered with NPCI through your PSP or bank.
 * qr-ivo does not issue keys.</b>
 *
 * <p><b>Warning:</b> Only enable signing with a key your PSP or bank has registered with NPCI.
 * A signature from an unregistered key can make UPI apps warn about or block the payment,
 * which is worse than an unsigned link. Signing is off by default.
 */
public final class RsaUpiLinkSigner implements UpiLinkSigner {

    private static final String ALGORITHM = "SHA256withRSA";

    private final PrivateKey privateKey;

    /**
     * Creates a signer.
     *
     * @param privateKey the RSA private key
     * @throws QrIvoException if the key is {@code null} or not an RSA key
     */
    public RsaUpiLinkSigner(PrivateKey privateKey) {
        if (privateKey == null) {
            throw new QrIvoException("Private key must not be null");
        }
        if (!"RSA".equals(privateKey.getAlgorithm())) {
            throw new QrIvoException("Private key is a " + privateKey.getAlgorithm()
                    + " key; expected an RSA key");
        }
        this.privateKey = privateKey;
    }

    /**
     * Signs a link.
     *
     * @param unsignedLink the complete link without {@code &sign=...}
     * @return the signature in Base64
     * @throws IllegalStateException if the key can't be used for signing
     */
    @Override
    public String sign(String unsignedLink) {
        try {
            Signature signature = Signature.getInstance(ALGORITHM);
            signature.initSign(privateKey);
            signature.update(unsignedLink.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(signature.sign());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Could not sign the UPI link with " + ALGORITHM, e);
        }
    }
}
