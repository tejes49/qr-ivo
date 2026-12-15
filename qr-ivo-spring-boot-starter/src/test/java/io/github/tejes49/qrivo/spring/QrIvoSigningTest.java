package io.github.tejes49.qrivo.spring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jayway.jsonpath.JsonPath;
import io.github.tejes49.qrivo.core.QrIvoException;
import io.github.tejes49.qrivo.core.RsaUpiLinkSigner;
import io.github.tejes49.qrivo.core.UpiLinkSigner;
import io.github.tejes49.qrivo.core.UpiPayment;
import io.github.tejes49.qrivo.core.UpiQrGenerator;
import io.github.tejes49.qrivo.spring.web.QrIvoController;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.Base64;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.core.io.FileSystemResource;

/** {@code qr-ivo.signing.*} and custom {@link UpiLinkSigner} beans. */
@ExtendWith(OutputCaptureExtension.class)
class QrIvoSigningTest {

    private static final String UNSIGNED =
            "upi://pay?pa=shop@okaxis&pn=Tejes%20Store&tr=ORD123&tn=Order%20123&am=499.00&cu=INR"
                    + "&mode=05&orgid=159761";

    private static KeyPair keys;

    @TempDir
    Path dir;

    private final ApplicationContextRunner payeeOnly = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(QrIvoAutoConfiguration.class))
            .withPropertyValues("qr-ivo.payee-vpa=shop@okaxis", "qr-ivo.payee-name=Tejes Store");

    private final ApplicationContextRunner configured =
            payeeOnly.withPropertyValues("qr-ivo.mode=05", "qr-ivo.org-id=159761");

    @BeforeAll
    static void generateKeys() throws GeneralSecurityException {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        keys = generator.generateKeyPair();
    }

    private static String pem(String type, byte[] der) {
        return "-----BEGIN " + type + "-----\n"
                + Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII)).encodeToString(der)
                + "\n-----END " + type + "-----\n";
    }

    private static String validPem() {
        return pem("PRIVATE KEY", keys.getPrivate().getEncoded());
    }

    private Path keyFile(String content) throws IOException {
        return Files.writeString(dir.resolve("secret-name.pem"), content);
    }

    private ApplicationContextRunner withKeyAt(String location) {
        return configured.withPropertyValues("qr-ivo.signing.private-key-location=" + location);
    }

    private static UpiPayment payment(QrIvo qrIvo) {
        return qrIvo.payment().amount(new BigDecimal("499")).note("Order 123").transactionRef("ORD123").build();
    }

    private static String link(QrIvo qrIvo) {
        return qrIvo.link(payment(qrIvo));
    }

    private static String expectedSigned() {
        return UNSIGNED + "&sign=" + new RsaUpiLinkSigner(keys.getPrivate()).sign(UNSIGNED)
                .replace("+", "%2B").replace("/", "%2F").replace("=", "%3D");
    }

    // ---------- Signed or not ----------

    @Test
    void noSigningConfigMeansUnsignedLinks() {
        configured.run(context -> {
            assertThat(context).doesNotHaveBean(UpiLinkSigner.class);
            assertThat(link(context.getBean(QrIvo.class))).isEqualTo(UNSIGNED);
        });
    }

    @Test
    void keyFileSignsLinksAndQrCodes() throws IOException {
        withKeyAt(keyFile(validPem()).toUri().toString()).run(context -> {
            assertThat(context).hasSingleBean(RsaUpiLinkSigner.class);
            QrIvo qrIvo = context.getBean(QrIvo.class);

            assertThat(link(qrIvo)).isEqualTo(expectedSigned());
            assertThat(qrIvo.qrPng(payment(qrIvo)))
                    .isEqualTo(UpiQrGenerator.png(expectedSigned(), qrIvo.qrOptions()));
            assertThat(qrIvo.qrSvg(payment(qrIvo)))
                    .isEqualTo(UpiQrGenerator.svg(expectedSigned(), qrIvo.qrOptions()));
        });
    }

    @Test
    void windowsLineEndingsInTheKeyFileAreFine() throws IOException {
        withKeyAt(keyFile(validPem().replace("\n", "\r\n")).toUri().toString())
                .run(context -> assertThat(link(context.getBean(QrIvo.class))).isEqualTo(expectedSigned()));
    }

    @Test
    void endpointReturnsSignedLinks() throws IOException {
        new WebApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        QrIvoAutoConfiguration.class, QrIvoWebAutoConfiguration.class))
                .withPropertyValues("qr-ivo.payee-vpa=shop@okaxis", "qr-ivo.payee-name=Tejes Store",
                        "qr-ivo.mode=05", "qr-ivo.org-id=159761",
                        "qr-ivo.signing.private-key-location=" + keyFile(validPem()).toUri())
                .run(context -> {
                    byte[] body = context.getBean(QrIvoController.class)
                            .link("499", "Order 123", "ORD123").getBody();
                    String link = JsonPath.read(new String(body, StandardCharsets.UTF_8), "$.link");
                    assertThat(link).isEqualTo(expectedSigned());
                });
    }

    @Test
    void customSignerBeanIsUsedInsteadOfTheKeyFile() {
        withKeyAt("file:/does/not/exist.pem")
                .withBean("mySigner", UpiLinkSigner.class, () -> unsigned -> "custom")
                .run(context -> {
                    assertThat(context).hasSingleBean(UpiLinkSigner.class);
                    assertThat(link(context.getBean(QrIvo.class))).isEqualTo(UNSIGNED + "&sign=custom");
                });
    }

    @Test
    void twoSignerBeansFailInsteadOfLeavingLinksUnsigned() {
        configured.withBean("a", UpiLinkSigner.class, () -> unsigned -> "a")
                .withBean("b", UpiLinkSigner.class, () -> unsigned -> "b")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void constructorsWithoutSpringAlsoHonourSigning() throws IOException {
        QrIvoProperties properties = new QrIvoProperties();
        properties.setPayeeVpa("shop@okaxis");
        properties.setPayeeName("Tejes Store");
        properties.setMode("05");
        properties.setOrgId("159761");
        assertThat(link(new QrIvo(properties))).isEqualTo(UNSIGNED);
        assertThat(link(new QrIvo(properties, unsigned -> "s"))).isEqualTo(UNSIGNED + "&sign=s");

        properties.getSigning().setPrivateKeyLocation(new FileSystemResource(keyFile(validPem())));
        assertThat(link(new QrIvo(properties))).isEqualTo(expectedSigned());
    }

    // ---------- Signing needs mode and org-id ----------

    private static void assertConfigError(ApplicationContextRunner runner, String message) {
        runner.run(context -> assertThat(context).getFailure().rootCause()
                .isInstanceOf(QrIvoException.class).hasMessage("Invalid qr-ivo configuration" + message));
    }

    @Test
    void signingWithoutModeOrOrgIdFailsAtStartup() throws IOException {
        String mode = "qr-ivo.mode: required because links are signed; expected a 2-digit mode, e.g. 05";
        String orgId = "qr-ivo.org-id: required because links are signed; expected your 6-digit organisation ID";
        ApplicationContextRunner keyFile = payeeOnly.withPropertyValues(
                "qr-ivo.signing.private-key-location=" + keyFile(validPem()).toUri());
        ApplicationContextRunner customBean =
                payeeOnly.withBean(UpiLinkSigner.class, () -> unsigned -> "custom");

        for (ApplicationContextRunner signing : List.of(keyFile, customBean)) {
            assertConfigError(signing, " (2 problems): " + mode + "; " + orgId);
            assertConfigError(signing.withPropertyValues("qr-ivo.org-id=159761"), ": " + mode);
            assertConfigError(signing.withPropertyValues("qr-ivo.mode=05", "qr-ivo.org-id="), ": " + orgId);
        }
    }

    @Test
    void badModeAndOrgIdFailAtStartupEvenWithoutSigning() {
        assertConfigError(payeeOnly.withPropertyValues("qr-ivo.mode=5", "qr-ivo.org-id=12"), " (2 problems): "
                + "qr-ivo.mode: Mode '5' must be exactly 2 digits, e.g. 01; "
                + "qr-ivo.org-id: Org ID '12' must be exactly 6 digits, e.g. 123456");
    }

    @Test
    void signedPaymentsNeedATransactionRef() {
        configured.withBean(UpiLinkSigner.class, () -> unsigned -> "custom").run(context -> {
            QrIvo qrIvo = context.getBean(QrIvo.class);
            assertThatThrownBy(() -> qrIvo.link(new BigDecimal("499"), "Order 123"))
                    .isInstanceOf(QrIvoException.class)
                    .hasMessage("Transaction ref is required when these are set: mode, org ID");
        });
    }

    @Test
    void paymentBuiltElsewhereWithoutModeIsNotSigned() {
        configured.withBean(UpiLinkSigner.class, () -> unsigned -> "custom").run(context -> {
            UpiPayment other = UpiPayment.builder().payeeVpa("shop@okaxis").payeeName("Shop").build();
            assertThatThrownBy(() -> context.getBean(QrIvo.class).link(other))
                    .isInstanceOf(QrIvoException.class)
                    .hasMessage("Signed links need mode (e.g. 05) and orgid, but both are not set");
        });
    }

    // ---------- Bad keys fail at startup, without leaking anything ----------

    private void assertStartupFails(String location, String message, CapturedOutput output, String... secrets) {
        withKeyAt(location).run(context -> {
            assertThat(context).getFailure().rootCause().isInstanceOf(QrIvoException.class)
                    .hasMessage("Invalid qr-ivo configuration: qr-ivo.signing.private-key-location: " + message);
            StringWriter trace = new StringWriter();
            context.getStartupFailure().printStackTrace(new PrintWriter(trace));
            assertThat(trace.toString()).doesNotContain(secrets);
            assertThat(output.getAll()).doesNotContain(secrets);
        });
    }

    @Test
    void missingFile(CapturedOutput output) {
        assertStartupFails(dir.resolve("secret-name.pem").toUri().toString(),
                "the key file does not exist or can't be read", output, "secret-name");
    }

    @Test
    void emptyLocation(CapturedOutput output) {
        assertStartupFails("", "is empty; expected a PEM file, e.g. file:/etc/keys/upi.pem", output, "secret-name");
    }

    @Test
    void keyPastedIntoThePropertyIsNotEchoed(CapturedOutput output) {
        assertStartupFails("SECRETKEYTEXT", "the key file does not exist or can't be read",
                output, "SECRETKEYTEXT");
    }

    @Test
    void notAPemFile(CapturedOutput output) throws IOException {
        assertStartupFails(keyFile("SECRETCONTENT").toUri().toString(),
                "the file is not a PKCS#8 private key; expected PEM text starting with -----BEGIN PRIVATE KEY-----",
                output, "SECRETCONTENT", "secret-name");
    }

    @Test
    void brokenKey(CapturedOutput output) throws IOException {
        assertStartupFails(keyFile(pem("PRIVATE KEY", "SECRETCONTENT".getBytes(StandardCharsets.UTF_8)))
                        .toUri().toString(), "the file does not contain a valid RSA private key",
                output, "SECRETCONTENT", "U0VDUkVUQ09OVEVOVA", "secret-name");
    }

    @Test
    void nonRsaKey(CapturedOutput output) throws Exception {
        byte[] ec = KeyPairGenerator.getInstance("EC").generateKeyPair().getPrivate().getEncoded();
        assertStartupFails(keyFile(pem("PRIVATE KEY", ec)).toUri().toString(),
                "the file does not contain a valid RSA private key", output, "secret-name");
    }

    @Test
    void pkcs1AndEncryptedKeysGetAHelpfulMessage(CapturedOutput output) throws IOException {
        assertStartupFails(keyFile(pem("RSA PRIVATE KEY", new byte[64])).toUri().toString(),
                "the key is in PKCS#1 format; convert it to PKCS#8 with"
                        + " 'openssl pkcs8 -topk8 -nocrypt -in old.pem -out new.pem'", output, "secret-name");
        assertStartupFails(keyFile(pem("ENCRYPTED PRIVATE KEY", new byte[64])).toUri().toString(),
                "the key is password-protected; expected an unencrypted PKCS#8 key", output, "secret-name");
    }
}
