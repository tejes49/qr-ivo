package io.github.tejes49.qrivo.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.EncodeHintType;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.NotFoundException;
import com.google.zxing.Result;
import com.google.zxing.client.j2se.BufferedImageLuminanceSource;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

class UpiQrGeneratorTest {

    /** The 3 example links from Phase 2. */
    static final String LINK_BASIC = UpiLinkBuilder.build(UpiPayment.builder()
            .payeeVpa("shop@okaxis").payeeName("Tejes Store")
            .amount(new BigDecimal("499")).note("Order 123").transactionRef("ORD123").build());

    static final String LINK_TAMIL = UpiLinkBuilder.build(UpiPayment.builder()
            .payeeVpa("kadai@oksbi").payeeName("தேஜஸ் கடை").merchantCode("5411")
            .amount(new BigDecimal("1E+3")).note("Tea & snacks #4").build());

    static final String LINK_NO_AMOUNT = UpiLinkBuilder.build(UpiPayment.builder()
            .payeeVpa("temple.trust@ybl").payeeName("Temple Trust").note("Donation").build());

    static final List<String> EXAMPLE_LINKS = List.of(LINK_BASIC, LINK_TAMIL, LINK_NO_AMOUNT);

    /**
     * Every example link at 100, 300 and 1000 px — except the Tamil link at 100 px:
     * it needs 57 modules x 2 px = 114 px, so it is rejected there (see
     * {@link #tamilLinkAt100IsRejectedBecauseModulesWouldBeOnePixel()}). 120 px is
     * the smallest size it scans back at.
     */
    static Stream<Arguments> linksAndSizes() {
        return Stream.of(
                Arguments.of(LINK_BASIC, 100), Arguments.of(LINK_BASIC, 300), Arguments.of(LINK_BASIC, 1000),
                Arguments.of(LINK_TAMIL, 120), Arguments.of(LINK_TAMIL, 300), Arguments.of(LINK_TAMIL, 1000),
                Arguments.of(LINK_NO_AMOUNT, 100), Arguments.of(LINK_NO_AMOUNT, 300),
                Arguments.of(LINK_NO_AMOUNT, 1000));
    }

    // ---------- helpers ----------

    private static BufferedImage readPng(byte[] png) throws IOException {
        BufferedImage image = ImageIO.read(new ByteArrayInputStream(png));
        assertThat(image).as("PNG must be readable by ImageIO").isNotNull();
        return image;
    }

    private static String decode(BufferedImage image) throws NotFoundException {
        BinaryBitmap bitmap = new BinaryBitmap(
                new HybridBinarizer(new BufferedImageLuminanceSource(image)));
        Result result = new MultiFormatReader().decode(bitmap,
                Map.of(DecodeHintType.TRY_HARDER, Boolean.TRUE));
        return result.getText();
    }

    private static final Pattern SVG_RUN = Pattern.compile("M(\\d+) (\\d+)h(\\d+)v1h-(\\d+)z");

    /** Rasterises our SVG path with Java2D, so the SVG can be scanned back too. */
    private static BufferedImage renderSvg(String svg, int pixelsPerModule) {
        Matcher vb = Pattern.compile("viewBox=\"0 0 (\\d+) (\\d+)\"").matcher(svg);
        assertThat(vb.find()).isTrue();
        int n = Integer.parseInt(vb.group(1));

        Matcher d = Pattern.compile(" d=\"([^\"]*)\"").matcher(svg);
        assertThat(d.find()).isTrue();
        String path = d.group(1);

        BufferedImage image = new BufferedImage(n * pixelsPerModule, n * pixelsPerModule,
                BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, image.getWidth(), image.getHeight());
        g.setColor(Color.BLACK);
        Matcher run = SVG_RUN.matcher(path);
        int consumed = 0;
        while (run.find()) {
            assertThat(run.start()).as("path has only M..h..v1h-..z segments").isEqualTo(consumed);
            assertThat(run.group(3)).isEqualTo(run.group(4));
            int x = Integer.parseInt(run.group(1));
            int y = Integer.parseInt(run.group(2));
            int w = Integer.parseInt(run.group(3));
            g.fillRect(x * pixelsPerModule, y * pixelsPerModule, w * pixelsPerModule, pixelsPerModule);
            consumed = run.end();
        }
        assertThat(consumed).as("whole path parsed").isEqualTo(path.length());
        g.dispose();
        return image;
    }

    private static int count(String haystack, String needle) {
        int count = 0;
        for (int i = haystack.indexOf(needle); i >= 0; i = haystack.indexOf(needle, i + 1)) {
            count++;
        }
        return count;
    }

    // ---------- PNG: scan-back ----------

    @ParameterizedTest(name = "[{index}] size {1}")
    @MethodSource("linksAndSizes")
    void pngScansBackToTheExactLink(String link, int size) throws Exception {
        byte[] png = UpiQrGenerator.png(link, QrOptions.ofSize(size));

        assertThat(decode(readPng(png))).isEqualTo(link);
    }

    @Test
    void tamilLinkAt100IsRejectedBecauseModulesWouldBeOnePixel() {
        assertThatThrownBy(() -> UpiQrGenerator.png(LINK_TAMIL, QrOptions.ofSize(100)))
                .isInstanceOf(QrIvoException.class)
                .hasMessage("This QR code needs at least 114 px (57 modules x 2 px), but size is 100."
                        + " Use a larger size, a smaller margin, or a shorter name/note.");
        assertThatThrownBy(() -> UpiQrGenerator.svg(LINK_TAMIL, QrOptions.ofSize(100)))
                .isInstanceOf(QrIvoException.class)
                .hasMessageStartingWith("This QR code needs at least 114 px");
    }

    @Test
    void tamilLinkAt114IsTheExactMinimum() throws Exception {
        assertThatThrownBy(() -> UpiQrGenerator.png(LINK_TAMIL, QrOptions.ofSize(113)))
                .isInstanceOf(QrIvoException.class);
        assertThat(decode(readPng(UpiQrGenerator.png(LINK_TAMIL, QrOptions.ofSize(114)))))
                .isEqualTo(LINK_TAMIL);
    }

    @ParameterizedTest
    @EnumSource(QrOptions.ErrorCorrection.class)
    void pngScansBackAtEveryErrorCorrectionLevel(QrOptions.ErrorCorrection level) throws Exception {
        byte[] png = UpiQrGenerator.png(LINK_TAMIL, QrOptions.defaults().withErrorCorrection(level));

        assertThat(decode(readPng(png))).isEqualTo(LINK_TAMIL);
    }

    @Test
    void pngWithZeroMarginStillScansBack() throws Exception {
        // Padding added to reach the exact size still acts as a quiet zone.
        byte[] png = UpiQrGenerator.png(LINK_BASIC, QrOptions.ofSize(333).withMargin(0));

        assertThat(decode(readPng(png))).isEqualTo(LINK_BASIC);
    }

    @Test
    void pngOfLongestRealisticPaymentScansBack() throws Exception {
        String link = UpiLinkBuilder.build(UpiPayment.builder()
                .payeeVpa("a-very.long_merchant-name.for-testing@okhdfcbank")
                .payeeName("ஸ்ரீ ".repeat(19)) // 5 code points each = 95 chars
                .merchantCode("5411").transactionRef("R".repeat(35))
                .note("नमस्ते ".repeat(7))
                .amount(new BigDecimal("99999.99")).build());

        byte[] png = UpiQrGenerator.png(link, QrOptions.ofSize(1000));

        assertThat(decode(readPng(png))).isEqualTo(link);
    }

    @Test
    void linkWithEveryParamScansBack() throws Exception {
        String link = UpiLinkBuilder.build(UpiMerchantParamsTest.everyParam().build());
        QrOptions options = QrOptions.ofSize(600);

        assertThat(decode(readPng(UpiQrGenerator.png(link, options)))).isEqualTo(link);
        assertThat(decode(renderSvg(UpiQrGenerator.svg(link, options), 8))).isEqualTo(link);
    }

    /** ZXing's own choice of mask, as used before 0.2.0, at 6 pixels per module. */
    private static BufferedImage drawnWithTheDefaultMask(String link) throws Exception {
        BitMatrix modules = new QRCodeWriter().encode(link, BarcodeFormat.QR_CODE, 0, 0, Map.of(
                EncodeHintType.CHARACTER_SET, "UTF-8", EncodeHintType.MARGIN, 2,
                EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M));
        int size = modules.getWidth() * 6;
        BufferedImage image = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                image.setRGB(x, y, modules.get(x / 6, y / 6) ? 0x000000 : 0xFFFFFF);
            }
        }
        return image;
    }

    @ParameterizedTest
    @ValueSource(strings = {"ORD230", "ORD300", "ORD353"})
    void dataThatLooksLikeACornerMarkerIsDrawnWithAnotherMask(String ref) throws Exception {
        String link = "upi://pay?pa=shop@okaxis&pn=Tejes%20Store&tr=" + ref + "&am=499.00&cu=INR";

        assertThatThrownBy(() -> decode(drawnWithTheDefaultMask(link)))
                .as("this link shows the problem").isInstanceOf(NotFoundException.class);
        for (int size : new int[] {150, 300, 800}) {
            assertThat(decode(readPng(UpiQrGenerator.png(link, QrOptions.ofSize(size))))).isEqualTo(link);
        }
        assertThat(decode(renderSvg(UpiQrGenerator.svg(link, QrOptions.defaults()), 8))).isEqualTo(link);
    }

    @Test
    void codesThatAlreadyScanLookTheSameAsIn010() throws Exception {
        for (String link : EXAMPLE_LINKS) {
            BufferedImage before = drawnWithTheDefaultMask(link);
            BufferedImage now = readPng(UpiQrGenerator.png(link, QrOptions.ofSize(before.getWidth())));
            for (int y = 0; y < now.getHeight(); y++) {
                for (int x = 0; x < now.getWidth(); x++) {
                    assertThat(now.getRGB(x, y) & 0xFFFFFF).isEqualTo(before.getRGB(x, y) & 0xFFFFFF);
                }
            }
        }
    }

    // ---------- PNG: format ----------

    @Test
    void pngStartsWithPngSignature() {
        byte[] png = UpiQrGenerator.png(LINK_BASIC, QrOptions.defaults());

        assertThat(png).startsWith(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A);
    }

    @ParameterizedTest
    @ValueSource(ints = {100, 137, 300, 512, 1000})
    void pngIsExactlyTheRequestedSize(int size) throws Exception {
        BufferedImage image = readPng(UpiQrGenerator.png(LINK_BASIC, QrOptions.ofSize(size)));

        assertThat(image.getWidth()).isEqualTo(size);
        assertThat(image.getHeight()).isEqualTo(size);
    }

    @Test
    void pngIsPureBlackAndWhite() throws Exception {
        BufferedImage image = readPng(UpiQrGenerator.png(LINK_BASIC, QrOptions.defaults()));

        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                int rgb = image.getRGB(x, y) & 0xFFFFFF;
                assertThat(rgb).isIn(0x000000, 0xFFFFFF);
            }
        }
        // corners are white (quiet zone)
        assertThat(image.getRGB(0, 0) & 0xFFFFFF).isEqualTo(0xFFFFFF);
    }

    @Test
    void nullOptionsMeansDefaults() throws Exception {
        assertThat(UpiQrGenerator.png(LINK_BASIC, null))
                .isEqualTo(UpiQrGenerator.png(LINK_BASIC, QrOptions.defaults()));
        assertThat(readPng(UpiQrGenerator.png(LINK_BASIC, null)).getWidth()).isEqualTo(300);
    }

    // ---------- SVG ----------

    @Test
    void svgStartsWithSvgAndHasCorrectSize() {
        String svg = UpiQrGenerator.svg(LINK_BASIC, QrOptions.ofSize(500));

        assertThat(svg).startsWith("<svg");
        assertThat(svg).contains(" width=\"500\"").contains(" height=\"500\"");
        assertThat(svg).contains("xmlns=\"http://www.w3.org/2000/svg\"");
        assertThat(svg).contains("shape-rendering=\"crispEdges\"");
        assertThat(svg).containsPattern("viewBox=\"0 0 (\\d+) \\1\"");
        assertThat(svg).endsWith("</svg>");
    }

    @Test
    void svgHasExactlyOnePath() {
        for (String link : EXAMPLE_LINKS) {
            String svg = UpiQrGenerator.svg(link, QrOptions.defaults());

            assertThat(count(svg, "<path")).as(link).isEqualTo(1);
            assertThat(count(svg, "<svg")).isEqualTo(1);
        }
    }

    @Test
    void svgHasWhiteBackgroundForDarkPages() {
        assertThat(UpiQrGenerator.svg(LINK_BASIC, QrOptions.defaults()))
                .contains("<rect width=\"").contains("fill=\"#fff\"");
    }

    @Test
    void svgViewBoxIsModulesPlusMargin() {
        // LINK_BASIC is 83 chars: QR version 5 at level M = 37 modules, + 2 x margin.
        assertThat(UpiQrGenerator.svg(LINK_BASIC, QrOptions.defaults()))
                .contains("viewBox=\"0 0 41 41\"");
        assertThat(UpiQrGenerator.svg(LINK_BASIC, QrOptions.defaults().withMargin(4)))
                .contains("viewBox=\"0 0 45 45\"");
    }

    @Test
    void svgScansBackToTheExactLink() throws Exception {
        for (String link : EXAMPLE_LINKS) {
            String svg = UpiQrGenerator.svg(link, QrOptions.defaults());

            assertThat(decode(renderSvg(svg, 8))).isEqualTo(link);
        }
    }

    @Test
    void svgEscapingIsNeverNeeded() {
        // The link only goes into the QR modules, never into the SVG text.
        String svg = UpiQrGenerator.svg("<script>&\"'", QrOptions.defaults());

        assertThat(svg).doesNotContain("<script").doesNotContain("&");
    }

    // ---------- Options & errors ----------

    @Test
    void defaultsAre300Margin2LevelM() {
        assertThat(QrOptions.defaults()).isEqualTo(new QrOptions(300, 2, QrOptions.ErrorCorrection.M));
        assertThat(QrOptions.ofSize(500)).isEqualTo(new QrOptions(500, 2, QrOptions.ErrorCorrection.M));
    }

    @ParameterizedTest
    @ValueSource(ints = {99, 1001, 0, -1, 100_000})
    void sizeOutOfRangeIsRejected(int size) {
        assertThatThrownBy(() -> QrOptions.ofSize(size))
                .isInstanceOf(QrIvoException.class)
                .hasMessage("QR size is " + size + " px; must be between 100 and 1000");
    }

    @Test
    void sizeBoundariesAreAccepted() {
        assertThat(QrOptions.ofSize(100).size()).isEqualTo(100);
        assertThat(QrOptions.ofSize(1000).size()).isEqualTo(1000);
    }

    @Test
    void badOptionsReportAllErrorsTogether() {
        assertThatThrownBy(() -> new QrOptions(5000, -1, null))
                .isInstanceOf(QrIvoException.class)
                .satisfies(e -> assertThat(((QrIvoException) e).getErrors()).containsExactly(
                        "QR size is 5000 px; must be between 100 and 1000",
                        "QR margin is -1; must be between 0 and 20",
                        "QR error correction must not be null; use one of L, M, Q, H"));
    }

    @Test
    void codeThatDoesNotFitTheSizeIsRejectedClearly() {
        String longLink = UpiLinkBuilder.build(UpiPayment.builder()
                .payeeVpa("shop@okaxis").payeeName("த".repeat(99)).note("த".repeat(50)).build());

        assertThatThrownBy(() -> UpiQrGenerator.png(longLink, QrOptions.ofSize(100)))
                .isInstanceOf(QrIvoException.class)
                .hasMessageStartingWith("This QR code needs at least ")
                .hasMessageContaining("but size is 100. Use a larger size");
        assertThatThrownBy(() -> UpiQrGenerator.svg(longLink, QrOptions.ofSize(100)))
                .isInstanceOf(QrIvoException.class);
        // ...but it works at a bigger size
        assertThat(UpiQrGenerator.png(longLink, QrOptions.ofSize(400))).isNotEmpty();
    }

    @Test
    void blankLinkIsRejected() {
        for (String link : new String[] {null, "", "  "}) {
            assertThatThrownBy(() -> UpiQrGenerator.png(link, QrOptions.defaults()))
                    .isInstanceOf(QrIvoException.class).hasMessage("Link must not be blank");
            assertThatThrownBy(() -> UpiQrGenerator.svg(link, QrOptions.defaults()))
                    .isInstanceOf(QrIvoException.class).hasMessage("Link must not be blank");
        }
    }

    @Test
    void textTooLongForAnyQrCodeIsRejected() {
        assertThatThrownBy(() -> UpiQrGenerator.png("x".repeat(5000), QrOptions.ofSize(1000)))
                .isInstanceOf(QrIvoException.class)
                .hasMessageStartingWith("Link is too long to fit in a QR code (5000 chars)");
    }

    // ---------- Determinism ----------

    @Test
    void sameInputGivesIdenticalBytes() {
        for (String link : EXAMPLE_LINKS) {
            QrOptions options = QrOptions.ofSize(400).withErrorCorrection(QrOptions.ErrorCorrection.Q);

            assertThat(UpiQrGenerator.png(link, options)).isEqualTo(UpiQrGenerator.png(link, options));
            assertThat(UpiQrGenerator.svg(link, options)).isEqualTo(UpiQrGenerator.svg(link, options));
        }
    }

    @Test
    void differentLinksGiveDifferentImages() {
        assertThat(UpiQrGenerator.png(LINK_BASIC, QrOptions.defaults()))
                .isNotEqualTo(UpiQrGenerator.png(LINK_NO_AMOUNT, QrOptions.defaults()));
    }
}
