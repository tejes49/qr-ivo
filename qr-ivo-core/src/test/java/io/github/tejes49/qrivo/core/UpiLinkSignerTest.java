package io.github.tejes49.qrivo.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.common.HybridBinarizer;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.security.Signature;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;

class UpiLinkSignerTest {

    private static final String SIGN = "&sign=";

    private static KeyPair keys;

    @BeforeAll
    static void generateKeys() throws GeneralSecurityException {
        keys = rsaKeys();
    }

    private static KeyPair rsaKeys() throws GeneralSecurityException {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        return generator.generateKeyPair();
    }

    private static UpiPayment simple() {
        return UpiPayment.builder().payeeVpa("shop@okaxis").payeeName("Tejes Store")
                .amount(new BigDecimal("499")).note("Order 123").transactionRef("ORD123")
                .mode("05").orgId("159761").build();
    }

    static Stream<UpiPayment> payments() {
        return Stream.of(
                simple(),
                UpiMerchantParamsTest.everyParam().build(),
                UpiPayment.builder().payeeVpa("shop@okaxis").payeeName("தேஜஸ் கடை")
                        .note("नमस्ते &sign=x").transactionRef("R1").mode("02").orgId("000001").build());
    }

    /** Verifies a link the way a UPI app would: everything before {@code &sign=} against the signature. */
    private static boolean verifies(String signedLink, PublicKey key) throws GeneralSecurityException {
        int at = signedLink.indexOf(SIGN);
        byte[] signature = Base64.getDecoder().decode(
                URLDecoder.decode(signedLink.substring(at + SIGN.length()), StandardCharsets.UTF_8));
        Signature verifier = Signature.getInstance("SHA256withRSA");
        verifier.initVerify(key);
        verifier.update(signedLink.substring(0, at).getBytes(StandardCharsets.UTF_8));
        return verifier.verify(signature);
    }

    // ---------- Signed links ----------

    @ParameterizedTest
    @MethodSource("payments")
    void signedLinkVerifiesWithThePublicKey(UpiPayment payment) throws Exception {
        String signed = UpiLinkBuilder.build(payment, new RsaUpiLinkSigner(keys.getPrivate()));

        assertThat(verifies(signed, keys.getPublic())).isTrue();
        assertThat(verifies(signed, rsaKeys().getPublic())).as("someone else's key").isFalse();
    }

    @Test
    void changingAnyCharacterBreaksTheSignature() throws Exception {
        String signed = UpiLinkBuilder.build(simple(), new RsaUpiLinkSigner(keys.getPrivate()));
        int end = signed.indexOf(SIGN);

        for (int i = 0; i < end; i++) {
            char other = signed.charAt(i) == '9' ? '8' : '9';
            String tampered = signed.substring(0, i) + other + signed.substring(i + 1);
            assertThat(verifies(tampered, keys.getPublic())).as(tampered).isFalse();
        }
    }

    @ParameterizedTest
    @MethodSource("payments")
    void signIsTheLastParamAndTheRestIsTheUnsignedLink(UpiPayment payment) {
        String signed = UpiLinkBuilder.build(payment, new RsaUpiLinkSigner(keys.getPrivate()));

        assertThat(signed).startsWith(UpiLinkBuilder.build(payment) + SIGN);
        assertThat(signed.substring(signed.indexOf(SIGN) + SIGN.length())).doesNotContain("&", "=");
    }

    @Test
    void signerGetsTheUnsignedLinkAndItsBase64IsUrlEncoded() {
        String unsigned = UpiLinkBuilder.build(simple());

        assertThat(UpiLinkBuilder.build(simple(), link -> {
            assertThat(link).isEqualTo(unsigned);
            return "a+b/c==";
        })).isEqualTo(unsigned + "&sign=a%2Bb%2Fc%3D%3D");
    }

    @ParameterizedTest
    @MethodSource("payments")
    void signedLinkScansBack(UpiPayment payment) throws Exception {
        String signed = UpiLinkBuilder.build(payment, new RsaUpiLinkSigner(keys.getPrivate()));

        BufferedImage image = ImageIO.read(new ByteArrayInputStream(
                UpiQrGenerator.png(signed, QrOptions.ofSize(800))));
        int[] pixels = image.getRGB(0, 0, 800, 800, null, 0, 800);
        String scanned = new MultiFormatReader().decode(
                new BinaryBitmap(new HybridBinarizer(new RGBLuminanceSource(800, 800, pixels))),
                Map.of(DecodeHintType.TRY_HARDER, true)).getText();

        assertThat(scanned).isEqualTo(signed);
        assertThat(verifies(scanned, keys.getPublic())).isTrue();
    }

    // ---------- Never silently unsigned ----------

    @Test
    void nullSignerOrPaymentIsRejected() {
        assertThatThrownBy(() -> UpiLinkBuilder.build(simple(), null))
                .isInstanceOf(QrIvoException.class).hasMessageStartingWith("Signer must not be null");
        assertThatThrownBy(() -> UpiLinkBuilder.build(null, link -> "x"))
                .isInstanceOf(QrIvoException.class).hasMessage("Payment must not be null");
    }

    @ParameterizedTest
    @NullAndEmptySource
    void signerReturningNothingIsAnError(String signature) {
        assertThatThrownBy(() -> UpiLinkBuilder.build(simple(), link -> signature))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("The UpiLinkSigner returned no signature");
    }

    // ---------- mode and orgid are required ----------

    @ParameterizedTest
    @CsvSource({
            ",   ,       both are",
            ",   159761, mode is",
            "05, ,       orgid is"
    })
    void signedLinksNeedModeAndOrgId(String mode, String orgId, String missing) {
        UpiPayment payment = UpiPayment.builder().payeeVpa("shop@okaxis").payeeName("Shop")
                .transactionRef("R1").mode(mode).orgId(orgId).build();

        assertThatThrownBy(() -> UpiLinkBuilder.build(payment, link -> {
            throw new AssertionError("must not sign");
        })).isInstanceOf(QrIvoException.class)
                .hasMessage("Signed links need mode (e.g. 05) and orgid, but " + missing + " not set");
        assertThat(UpiLinkBuilder.build(payment)).as("unsigned links don't need them").doesNotContain(SIGN);
    }

    // ---------- Key checks ----------

    @Test
    void onlyRsaKeysAreAccepted() throws Exception {
        assertThatThrownBy(() -> new RsaUpiLinkSigner(null))
                .isInstanceOf(QrIvoException.class).hasMessage("Private key must not be null");
        KeyPair ec = KeyPairGenerator.getInstance("EC").generateKeyPair();
        assertThatThrownBy(() -> new RsaUpiLinkSigner(ec.getPrivate()))
                .isInstanceOf(QrIvoException.class)
                .hasMessage("Private key is a EC key; expected an RSA key");
    }

    @Test
    void oneSignerCanBeSharedByManyThreads() {
        UpiLinkSigner signer = new RsaUpiLinkSigner(keys.getPrivate());
        String expected = UpiLinkBuilder.build(simple(), signer); // this RSA signature is deterministic

        List<String> links = Stream.generate(UpiLinkSignerTest::simple).limit(200).parallel()
                .map(payment -> UpiLinkBuilder.build(payment, signer)).toList();

        assertThat(links).hasSize(200).containsOnly(expected);
    }
}
