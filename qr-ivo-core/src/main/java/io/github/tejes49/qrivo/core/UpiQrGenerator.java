package io.github.tejes49.qrivo.core;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.DecodeHintType;
import com.google.zxing.EncodeHintType;
import com.google.zxing.ReaderException;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.Decoder;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import com.google.zxing.qrcode.detector.Detector;
import com.google.zxing.qrcode.encoder.QRCode;
import java.awt.image.BufferedImage;
import java.awt.image.WritableRaster;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.Map;
import javax.imageio.ImageIO;
import javax.imageio.stream.ImageOutputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;

/**
 * Turns a link (usually from {@link UpiLinkBuilder}) into a QR code image, as PNG or SVG.
 *
 * <p>Output is deterministic: the same link and options always give the same bytes.
 * Works offline and headless; no files are written.
 *
 * <p>Every code is read back before it is returned. In some links, part of the data
 * happens to look like one of the three corner markers and can mislead a scanner. Such a link is
 * drawn with another of the QR standard's mask patterns: same content, same size, different dots.
 *
 * <pre>{@code
 * byte[] png = UpiQrGenerator.png(link, QrOptions.defaults());
 * String svg = UpiQrGenerator.svg(link, QrOptions.ofSize(500));
 * }</pre>
 */
public final class UpiQrGenerator {

    /**
     * Every QR module must get at least this many pixels. With 1 pixel per module,
     * standard scanners (e.g. ZXing's camera detector) can no longer find the code.
     */
    public static final int MIN_PIXELS_PER_MODULE = 2;

    /**
     * Pixels per module at which a code is read back, besides the exact layout of the PNG. Scanners
     * sample every few rows, so whether stray data is mistaken for a corner marker depends a little on
     * the scale, and an image is often resized before it is scanned.
     */
    private static final int[] CHECKED_SCALES = {2, 3, 4, 5, 8};

    private UpiQrGenerator() {
    }

    /**
     * Draws the link as a black-on-white PNG image of exactly {@code options.size()} pixels square.
     *
     * <p>Each module is a whole number of pixels (at least {@value #MIN_PIXELS_PER_MODULE}),
     * so edges stay crisp; leftover pixels become extra white border around the centred code.
     *
     * @param link    the text to encode, e.g. a {@code upi://pay?...} link
     * @param options size, margin and error correction; {@code null} means {@link QrOptions#defaults()}
     * @return the PNG file bytes
     * @throws QrIvoException if the link is blank or the code does not fit in that size
     */
    public static byte[] png(String link, QrOptions options) {
        QrOptions opts = options != null ? options : QrOptions.defaults();
        BitMatrix modules = encode(link, opts);
        int n = modules.getWidth();
        int size = opts.size();
        int scale = size / n;
        int offset = (size - n * scale) / 2;

        // 1-bit image: sample 0 = black, 1 = white. Plain JDK, no java.awt.Graphics needed.
        BufferedImage image = new BufferedImage(size, size, BufferedImage.TYPE_BYTE_BINARY);
        WritableRaster raster = image.getRaster();
        int[] white = new int[size * size];
        Arrays.fill(white, 1);
        raster.setSamples(0, 0, size, size, 0, white);
        int[] black = new int[scale * scale]; // all 0
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                if (modules.get(x, y)) {
                    raster.setSamples(offset + x * scale, offset + y * scale, scale, scale, 0, black);
                }
            }
        }

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        // Memory cache: never touches the disk, even if ImageIO's disk cache is enabled.
        try (ImageOutputStream ios = new MemoryCacheImageOutputStream(out)) {
            if (!ImageIO.write(image, "png", ios)) {
                throw new IllegalStateException("No PNG writer available in this JVM");
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Could not write QR PNG", e);
        }
        return out.toByteArray();
    }

    /**
     * Draws the link as a black-on-white SVG image, {@code options.size()} pixels square.
     *
     * <p>All dark modules are drawn as a single {@code <path>} in module units, scaled
     * by the {@code viewBox}, on a white background so it stays scannable on dark pages.
     *
     * @param link    the text to encode, e.g. a {@code upi://pay?...} link
     * @param options size, margin and error correction; {@code null} means {@link QrOptions#defaults()}
     * @return the SVG document, starting with {@code <svg}
     * @throws QrIvoException if the link is blank or does not fit in a QR code of that size
     */
    public static String svg(String link, QrOptions options) {
        QrOptions opts = options != null ? options : QrOptions.defaults();
        BitMatrix modules = encode(link, opts);
        int n = modules.getWidth();

        StringBuilder path = new StringBuilder();
        for (int y = 0; y < n; y++) {
            int x = 0;
            while (x < n) {
                if (!modules.get(x, y)) {
                    x++;
                    continue;
                }
                int start = x;
                while (x < n && modules.get(x, y)) {
                    x++;
                }
                int run = x - start;
                // One horizontal run of dark modules = one 1-module-high rectangle.
                path.append('M').append(start).append(' ').append(y)
                        .append('h').append(run).append("v1h-").append(run).append('z');
            }
        }

        int size = opts.size();
        return "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"" + size + "\" height=\"" + size
                + "\" viewBox=\"0 0 " + n + " " + n + "\" shape-rendering=\"crispEdges\">"
                + "<rect width=\"" + n + "\" height=\"" + n + "\" fill=\"#fff\"/>"
                + "<path fill=\"#000\" d=\"" + path + "\"/>"
                + "</svg>";
    }

    /**
     * Encodes the link as one bit per module (quiet-zone margin included) and checks that
     * the code fits in {@code opts.size()} pixels at {@value #MIN_PIXELS_PER_MODULE} px per module.
     */
    private static BitMatrix encode(String link, QrOptions opts) {
        if (link == null || link.isBlank()) {
            throw new QrIvoException("Link must not be blank");
        }
        Map<EncodeHintType, Object> hints = new EnumMap<>(EncodeHintType.class);
        hints.put(EncodeHintType.CHARACTER_SET, StandardCharsets.UTF_8.name());
        hints.put(EncodeHintType.MARGIN, opts.margin());
        hints.put(EncodeHintType.ERROR_CORRECTION, toZxing(opts.errorCorrection()));
        BitMatrix matrix = encode(link, hints);
        int needed = matrix.getWidth() * MIN_PIXELS_PER_MODULE;
        if (needed > opts.size()) {
            throw new QrIvoException("This QR code needs at least " + needed + " px ("
                    + matrix.getWidth() + " modules x " + MIN_PIXELS_PER_MODULE + " px), but size is "
                    + opts.size() + ". Use a larger size, a smaller margin, or a shorter name/note.");
        }
        if (readsBack(matrix, link, opts.size())) {
            return matrix;
        }
        for (int mask = 0; mask < QRCode.NUM_MASK_PATTERNS; mask++) {
            hints.put(EncodeHintType.QR_MASK_PATTERN, mask);
            BitMatrix other = encode(link, hints); // same size: the mask only flips data modules
            if (readsBack(other, link, opts.size())) {
                return other;
            }
        }
        return matrix; // still a valid QR code, and many scanners cope better than this check
    }

    private static BitMatrix encode(String link, Map<EncodeHintType, Object> hints) {
        try {
            // width/height 0 = no scaling: one bit per module
            return new QRCodeWriter().encode(link, BarcodeFormat.QR_CODE, 0, 0, hints);
        } catch (WriterException e) {
            throw new QrIvoException("Link is too long to fit in a QR code (" + link.length()
                    + " chars): " + e.getMessage());
        }
    }

    /** Scans the code the way a scanner does, as the PNG of that size and at some other scales. */
    private static boolean readsBack(BitMatrix modules, String link, int size) {
        if (!scans(enlarge(modules, size), link)) {
            return false;
        }
        for (int scale : CHECKED_SCALES) {
            if (!scans(enlarge(modules, modules.getWidth() * scale), link)) {
                return false;
            }
        }
        return true;
    }

    /** Finds and decodes the code without being told where it is. */
    private static boolean scans(BitMatrix image, String link) {
        Map<DecodeHintType, Object> hints = Map.of(DecodeHintType.TRY_HARDER, Boolean.TRUE);
        try {
            BitMatrix found = new Detector(image).detect(hints).getBits();
            return new Decoder().decode(found, hints).getText().equals(link);
        } catch (ReaderException e) {
            return false;
        }
    }

    /** The same layout as {@link #png}: whole pixels per module, centred. */
    private static BitMatrix enlarge(BitMatrix modules, int size) {
        int n = modules.getWidth();
        int scale = size / n;
        int offset = (size - n * scale) / 2;
        BitMatrix result = new BitMatrix(size);
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                if (modules.get(x, y)) {
                    result.setRegion(offset + x * scale, offset + y * scale, scale, scale);
                }
            }
        }
        return result;
    }

    private static ErrorCorrectionLevel toZxing(QrOptions.ErrorCorrection level) {
        return switch (level) {
            case L -> ErrorCorrectionLevel.L;
            case M -> ErrorCorrectionLevel.M;
            case Q -> ErrorCorrectionLevel.Q;
            case H -> ErrorCorrectionLevel.H;
        };
    }
}
