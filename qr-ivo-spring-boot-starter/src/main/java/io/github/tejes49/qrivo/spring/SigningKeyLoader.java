package io.github.tejes49.qrivo.spring;

import io.github.tejes49.qrivo.core.QrIvoException;
import io.github.tejes49.qrivo.core.RsaUpiLinkSigner;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Base64;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.core.io.Resource;

/**
 * Loads the signing key from a PEM (PKCS#8) file.
 *
 * <p>Error messages never contain the key, the file's contents or its location (someone may paste
 * the key itself into the property by mistake). For the same reason the original exceptions are
 * not attached as causes.
 */
final class SigningKeyLoader {

    static final String PROPERTY = "qr-ivo.signing.private-key-location";

    private static final Pattern PKCS8_PEM = Pattern.compile(
            "-----BEGIN PRIVATE KEY-----([A-Za-z0-9+/=\\s]+)-----END PRIVATE KEY-----");

    private SigningKeyLoader() {
    }

    static RsaUpiLinkSigner load(Resource location) {
        if (location == null) {
            throw failure("is empty; expected a PEM file, e.g. file:/etc/keys/upi.pem");
        }
        String pem = read(location);
        if (pem.contains("-----BEGIN ENCRYPTED PRIVATE KEY-----")) {
            throw failure("the key is password-protected; expected an unencrypted PKCS#8 key");
        }
        if (pem.contains("-----BEGIN RSA PRIVATE KEY-----")) {
            throw failure("the key is in PKCS#1 format; convert it to PKCS#8 with"
                    + " 'openssl pkcs8 -topk8 -nocrypt -in old.pem -out new.pem'");
        }
        Matcher matcher = PKCS8_PEM.matcher(pem);
        if (!matcher.find()) {
            throw failure("the file is not a PKCS#8 private key;"
                    + " expected PEM text starting with -----BEGIN PRIVATE KEY-----");
        }
        try {
            byte[] der = Base64.getDecoder().decode(matcher.group(1).replaceAll("\\s", ""));
            return new RsaUpiLinkSigner(
                    KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(der)));
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw failure("the file does not contain a valid RSA private key");
        }
    }

    private static String read(Resource location) {
        try (InputStream in = location.getInputStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw failure("the key file does not exist or can't be read");
        }
    }

    private static QrIvoException failure(String message) {
        return new QrIvoException("Invalid qr-ivo configuration", List.of(PROPERTY + ": " + message));
    }
}
