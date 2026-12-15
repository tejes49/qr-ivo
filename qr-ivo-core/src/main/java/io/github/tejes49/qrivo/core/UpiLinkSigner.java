package io.github.tejes49.qrivo.core;

/**
 * Signs UPI links. Pass one to {@link UpiLinkBuilder#build(UpiPayment, UpiLinkSigner)}, which adds
 * the result to the link as its last parameter, {@code sign}.
 *
 * <p><b>Signing only helps if this key is registered with NPCI through your PSP or bank.
 * qr-ivo does not issue keys.</b>
 *
 * <p><b>Warning:</b> Only enable signing with a key your PSP or bank has registered with NPCI.
 * A signature from an unregistered key can make UPI apps warn about or block the payment,
 * which is worse than an unsigned link. Signing is off by default.
 *
 * <p>{@link RsaUpiLinkSigner} covers the usual case of an RSA private key. Implement this interface
 * yourself to sign with a key that never leaves a key store or HSM. Implementations must be
 * thread-safe and must never log the key.
 */
@FunctionalInterface
public interface UpiLinkSigner {

    /**
     * Signs a link.
     *
     * @param unsignedLink the complete link without {@code &sign=...}, exactly as it appears in the
     *                     signed link
     * @return the signature in Base64, <b>not</b> URL-encoded; never {@code null} or blank
     */
    String sign(String unsignedLink);
}
