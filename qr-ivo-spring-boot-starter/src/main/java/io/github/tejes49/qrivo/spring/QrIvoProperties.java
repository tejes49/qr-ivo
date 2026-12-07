package io.github.tejes49.qrivo.spring;

import io.github.tejes49.qrivo.core.QrOptions;
import java.math.BigDecimal;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuration for qr-ivo, bound from {@code qr-ivo.*} in {@code application.yml}.
 *
 * <p>Values are checked when the {@link QrIvo} bean is created, so bad config stops
 * the application at startup with a message naming the property.
 */
@ConfigurationProperties(prefix = "qr-ivo")
public class QrIvoProperties {

    /** Payee UPI ID (VPA) that receives every payment, e.g. shop@okaxis. Required. */
    private String payeeVpa;

    /** Payee name shown to the customer in their UPI app. Required. */
    private String payeeName;

    /** 4-digit merchant category code. Only for merchant UPI accounts. */
    private String merchantCode;

    /** Largest amount allowed in one payment, e.g. 100000.00. Unset means no limit. */
    private BigDecimal maxAmount;

    /** Longest transaction note allowed, in characters. */
    private int noteMaxLength = 50;

    /** Default QR code settings. */
    private final Qr qr = new Qr();

    /** REST endpoint settings. */
    private final Web web = new Web();

    /** Creates properties with default values; Spring Boot fills them from config. */
    public QrIvoProperties() {
    }

    /**
     * Returns the payee UPI ID.
     *
     * @return the payee UPI ID
     */
    public String getPayeeVpa() {
        return payeeVpa;
    }

    /**
     * Sets the payee UPI ID.
     *
     * @param payeeVpa e.g. {@code shop@okaxis}
     */
    public void setPayeeVpa(String payeeVpa) {
        this.payeeVpa = payeeVpa;
    }

    /**
     * Returns the payee name.
     *
     * @return the payee name
     */
    public String getPayeeName() {
        return payeeName;
    }

    /**
     * Sets the payee name.
     *
     * @param payeeName the name customers see
     */
    public void setPayeeName(String payeeName) {
        this.payeeName = payeeName;
    }

    /**
     * Returns the merchant category code.
     *
     * @return the code, or {@code null}
     */
    public String getMerchantCode() {
        return merchantCode;
    }

    /**
     * Sets the merchant category code.
     *
     * @param merchantCode 4 digits, e.g. {@code 5411}
     */
    public void setMerchantCode(String merchantCode) {
        this.merchantCode = merchantCode;
    }

    /**
     * Returns the maximum amount per payment.
     *
     * @return the maximum, or {@code null} for no limit
     */
    public BigDecimal getMaxAmount() {
        return maxAmount;
    }

    /**
     * Sets the maximum amount per payment.
     *
     * @param maxAmount the maximum, or {@code null} for no limit
     */
    public void setMaxAmount(BigDecimal maxAmount) {
        this.maxAmount = maxAmount;
    }

    /**
     * Returns the maximum note length.
     *
     * @return the maximum note length in characters
     */
    public int getNoteMaxLength() {
        return noteMaxLength;
    }

    /**
     * Sets the maximum note length.
     *
     * @param noteMaxLength the maximum note length in characters
     */
    public void setNoteMaxLength(int noteMaxLength) {
        this.noteMaxLength = noteMaxLength;
    }

    /**
     * Returns the QR code settings.
     *
     * @return the QR code settings
     */
    public Qr getQr() {
        return qr;
    }

    /**
     * Returns the REST endpoint settings.
     *
     * @return the endpoint settings
     */
    public Web getWeb() {
        return web;
    }

    /** Default QR code settings ({@code qr-ivo.qr.*}). */
    public static class Qr {

        /** Width and height of QR images in pixels (100 to 1000). */
        private int size = 300;

        /** Quiet zone around the QR code, in modules (0 to 20). */
        private int margin = 2;

        /** Error-correction level: L, M, Q or H. Higher survives more damage but is denser. */
        private QrOptions.ErrorCorrection errorCorrection = QrOptions.ErrorCorrection.M;

        /** Creates QR settings with default values. */
        public Qr() {
        }

        /**
         * Returns the QR size.
         *
         * @return size in pixels
         */
        public int getSize() {
            return size;
        }

        /**
         * Sets the QR size.
         *
         * @param size size in pixels
         */
        public void setSize(int size) {
            this.size = size;
        }

        /**
         * Returns the QR margin.
         *
         * @return margin in modules
         */
        public int getMargin() {
            return margin;
        }

        /**
         * Sets the QR margin.
         *
         * @param margin margin in modules
         */
        public void setMargin(int margin) {
            this.margin = margin;
        }

        /**
         * Returns the error-correction level.
         *
         * @return the level
         */
        public QrOptions.ErrorCorrection getErrorCorrection() {
            return errorCorrection;
        }

        /**
         * Sets the error-correction level.
         *
         * @param errorCorrection the level
         */
        public void setErrorCorrection(QrOptions.ErrorCorrection errorCorrection) {
            this.errorCorrection = errorCorrection;
        }
    }

    /** REST endpoint settings ({@code qr-ivo.web.*}). */
    public static class Web {

        /** Whether to expose the /qr and /link endpoints (servlet web apps only). */
        private boolean enabled = true;

        /** Base path of the endpoints. */
        private String basePath = "/qr-ivo";

        /** Largest QR size, in pixels, the endpoint will generate. */
        private int maxSize = 1000;

        /** Creates endpoint settings with default values. */
        public Web() {
        }

        /**
         * Returns whether the endpoints are enabled.
         *
         * @return {@code true} if enabled
         */
        public boolean isEnabled() {
            return enabled;
        }

        /**
         * Sets whether the endpoints are enabled.
         *
         * @param enabled {@code false} to turn them off
         */
        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        /**
         * Returns the endpoint base path.
         *
         * @return the base path
         */
        public String getBasePath() {
            return basePath;
        }

        /**
         * Sets the endpoint base path.
         *
         * @param basePath e.g. {@code /qr-ivo}
         */
        public void setBasePath(String basePath) {
            this.basePath = basePath;
        }

        /**
         * Returns the largest QR size the endpoint will make.
         *
         * @return size in pixels
         */
        public int getMaxSize() {
            return maxSize;
        }

        /**
         * Sets the largest QR size the endpoint will make.
         *
         * @param maxSize size in pixels
         */
        public void setMaxSize(int maxSize) {
            this.maxSize = maxSize;
        }
    }
}
