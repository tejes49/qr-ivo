package io.github.tejes49.qrivo.spring;

import io.github.tejes49.qrivo.core.QrOptions;
import io.github.tejes49.qrivo.core.UpiValidator;
import java.math.BigDecimal;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.DeprecatedConfigurationProperty;
import org.springframework.core.io.Resource;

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

    /**
     * 2-digit UPI mode added to every link, e.g. 05 (secure intent). Required when links are signed.
     * When set, every payment needs a transaction ref.
     */
    private String mode;

    /**
     * 6-digit organisation ID added to every link. Required when links are signed. When set, every
     * payment needs a transaction ref.
     */
    private String orgId;

    /** Largest amount allowed in one payment, e.g. 100000.00. Unset means no limit. */
    private BigDecimal maxAmount;

    /** Longest transaction note allowed, in characters. */
    private Integer noteMaxLength; // null = not set, so it doesn't override the profile

    /** Validation limits. */
    private final Limits limits = new Limits();

    /** Link signing settings. */
    private final Signing signing = new Signing();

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
     * Returns the UPI mode added to every link.
     *
     * @return the UPI mode, or {@code null}
     */
    public String getMode() {
        return mode;
    }

    /**
     * Sets the UPI mode added to every link.
     *
     * @param mode 2 digits, e.g. {@code 05}
     */
    public void setMode(String mode) {
        this.mode = mode;
    }

    /**
     * Returns the organisation ID added to every link.
     *
     * @return the organisation ID, or {@code null}
     */
    public String getOrgId() {
        return orgId;
    }

    /**
     * Sets the organisation ID added to every link.
     *
     * @param orgId 6 digits
     */
    public void setOrgId(String orgId) {
        this.orgId = orgId;
    }

    /**
     * Returns the value of the old {@code qr-ivo.max-amount} property only. For the limit that
     * is really applied, use {@link QrIvo#limits()}.
     *
     * @return the maximum, or {@code null} if not set
     * @deprecated use {@link Limits#getMaxAmount()}
     */
    @Deprecated(since = "0.2.0")
    @DeprecatedConfigurationProperty(replacement = "qr-ivo.limits.max-amount", since = "0.2.0")
    public BigDecimal getMaxAmount() {
        return maxAmount;
    }

    /**
     * Sets the maximum amount per payment.
     *
     * @param maxAmount the maximum, or {@code null} for no limit
     * @deprecated use {@link Limits#setMaxAmount(BigDecimal)}
     */
    @Deprecated(since = "0.2.0")
    public void setMaxAmount(BigDecimal maxAmount) {
        this.maxAmount = maxAmount;
    }

    /**
     * Returns the value of the old {@code qr-ivo.note-max-length} property only. For the limit
     * that is really applied, use {@link QrIvo#limits()}.
     *
     * @return the maximum note length in characters; 50 if not set
     * @deprecated use {@link Limits#getNoteMaxLength()}
     */
    @Deprecated(since = "0.2.0")
    @DeprecatedConfigurationProperty(replacement = "qr-ivo.limits.note-max-length", since = "0.2.0")
    public int getNoteMaxLength() {
        return noteMaxLength != null ? noteMaxLength : UpiValidator.DEFAULT_NOTE_MAX_LENGTH;
    }

    /** The old note limit, or {@code null} if it was never set. Not a getter, so it isn't bound. */
    Integer noteMaxLengthIfSet() {
        return noteMaxLength;
    }

    /**
     * Sets the maximum note length.
     *
     * @param noteMaxLength the maximum note length in characters
     * @deprecated use {@link Limits#setNoteMaxLength(Integer)}
     */
    @Deprecated(since = "0.2.0")
    public void setNoteMaxLength(int noteMaxLength) {
        this.noteMaxLength = noteMaxLength;
    }

    /**
     * Returns the validation limits.
     *
     * @return the limits settings
     */
    public Limits getLimits() {
        return limits;
    }

    /**
     * Returns the link signing settings.
     *
     * @return the signing settings
     */
    public Signing getSigning() {
        return signing;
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

    /**
     * Validation limits ({@code qr-ivo.limits.*}). A value set here beats the profile and the
     * old top-level property.
     */
    public static class Limits {

        /** Starting set of limits: strict, default or lenient. Other limits override it. */
        private Profile profile = Profile.DEFAULT;

        /** Largest amount allowed in one payment, e.g. 100000.00. Unset means no limit. */
        private BigDecimal maxAmount;

        /** Longest transaction note allowed, in characters. Unset means the profile's value. */
        private Integer noteMaxLength;

        /** Longest payee name allowed, in characters. Unset means the profile's value. */
        private Integer payeeNameMaxLength;

        /** Longest transaction ref allowed, in characters. Unset means the profile's value. */
        private Integer transactionRefMaxLength;

        /** Longest transaction ID allowed, in characters. Unset means the profile's value. */
        private Integer transactionIdMaxLength;

        /** Longest reference URL allowed, in characters. Unset means the profile's value. */
        private Integer referenceUrlMaxLength;

        /** Longest merchant, store or terminal ID allowed, in characters. Unset means the profile's value. */
        private Integer merchantIdMaxLength;

        /** Creates limits settings with default values. */
        public Limits() {
        }

        /**
         * Returns the limits profile.
         *
         * @return the profile
         */
        public Profile getProfile() {
            return profile;
        }

        /**
         * Sets the limits profile.
         *
         * @param profile the profile; {@code null} means {@link Profile#DEFAULT}
         */
        public void setProfile(Profile profile) {
            this.profile = profile != null ? profile : Profile.DEFAULT;
        }

        /**
         * Returns the maximum amount per payment.
         *
         * @return the maximum, or {@code null} if not set
         */
        public BigDecimal getMaxAmount() {
            return maxAmount;
        }

        /**
         * Sets the maximum amount per payment.
         *
         * @param maxAmount the maximum, or {@code null} to use the profile's value
         */
        public void setMaxAmount(BigDecimal maxAmount) {
            this.maxAmount = maxAmount;
        }

        /**
         * Returns the maximum note length.
         *
         * @return the maximum in characters, or {@code null} if not set
         */
        public Integer getNoteMaxLength() {
            return noteMaxLength;
        }

        /**
         * Sets the maximum note length.
         *
         * @param noteMaxLength the maximum in characters, or {@code null} to use the profile's value
         */
        public void setNoteMaxLength(Integer noteMaxLength) {
            this.noteMaxLength = noteMaxLength;
        }

        /**
         * Returns the maximum payee name length.
         *
         * @return the maximum in characters, or {@code null} if not set
         */
        public Integer getPayeeNameMaxLength() {
            return payeeNameMaxLength;
        }

        /**
         * Sets the maximum payee name length.
         *
         * @param payeeNameMaxLength the maximum in characters, or {@code null} to use the profile's value
         */
        public void setPayeeNameMaxLength(Integer payeeNameMaxLength) {
            this.payeeNameMaxLength = payeeNameMaxLength;
        }

        /**
         * Returns the maximum transaction ref length.
         *
         * @return the maximum in characters, or {@code null} if not set
         */
        public Integer getTransactionRefMaxLength() {
            return transactionRefMaxLength;
        }

        /**
         * Sets the maximum transaction ref length.
         *
         * @param transactionRefMaxLength the maximum in characters, or {@code null} to use the profile's value
         */
        public void setTransactionRefMaxLength(Integer transactionRefMaxLength) {
            this.transactionRefMaxLength = transactionRefMaxLength;
        }

        /**
         * Returns the maximum transaction ID length.
         *
         * @return the maximum in characters, or {@code null} if not set
         */
        public Integer getTransactionIdMaxLength() {
            return transactionIdMaxLength;
        }

        /**
         * Sets the maximum transaction ID length.
         *
         * @param transactionIdMaxLength the maximum in characters, or {@code null} to use the profile's value
         */
        public void setTransactionIdMaxLength(Integer transactionIdMaxLength) {
            this.transactionIdMaxLength = transactionIdMaxLength;
        }

        /**
         * Returns the maximum reference URL length.
         *
         * @return the maximum in characters, or {@code null} if not set
         */
        public Integer getReferenceUrlMaxLength() {
            return referenceUrlMaxLength;
        }

        /**
         * Sets the maximum reference URL length.
         *
         * @param referenceUrlMaxLength the maximum in characters, or {@code null} to use the profile's value
         */
        public void setReferenceUrlMaxLength(Integer referenceUrlMaxLength) {
            this.referenceUrlMaxLength = referenceUrlMaxLength;
        }

        /**
         * Returns the maximum merchant, store and terminal ID length.
         *
         * @return the maximum in characters, or {@code null} if not set
         */
        public Integer getMerchantIdMaxLength() {
            return merchantIdMaxLength;
        }

        /**
         * Sets the maximum merchant, store and terminal ID length.
         *
         * @param merchantIdMaxLength the maximum in characters, or {@code null} to use the profile's value
         */
        public void setMerchantIdMaxLength(Integer merchantIdMaxLength) {
            this.merchantIdMaxLength = merchantIdMaxLength;
        }

        /** A named starting set of limits. */
        public enum Profile {

            /** The 0.1.0 limits. */
            STRICT,

            /** The recommended limits; currently the same as {@link #STRICT}. */
            DEFAULT,

            /** Longer notes (80 characters). Some UPI apps may shorten or reject them. */
            LENIENT;

            UpiValidator.Limits toLimits() {
                return switch (this) {
                    case STRICT -> UpiValidator.Limits.strict();
                    case DEFAULT -> UpiValidator.Limits.defaults();
                    case LENIENT -> UpiValidator.Limits.lenient();
                };
            }
        }
    }

    /**
     * Link signing settings ({@code qr-ivo.signing.*}). Signing only helps if this key is registered
     * with NPCI through your PSP or bank. qr-ivo does not issue keys.
     *
     * <p><b>Warning:</b> Only enable signing with a key your PSP or bank has registered with NPCI.
     * A signature from an unregistered key can make UPI apps warn about or block the payment,
     * which is worse than an unsigned link. Signing is off by default.
     *
     * <p>Signing also needs {@code qr-ivo.mode} and {@code qr-ivo.org-id}.
     */
    public static class Signing {

        /**
         * Unencrypted PKCS#8 PEM file with the RSA private key that signs links, e.g.
         * file:/etc/keys/upi.pem. Unset means links are not signed. Only use a key your PSP or bank
         * has registered with NPCI.
         */
        private Resource privateKeyLocation;

        /** Creates signing settings with signing turned off. */
        public Signing() {
        }

        /**
         * Returns where the private key is.
         *
         * @return the PEM file, or {@code null} if links are not signed
         */
        public Resource getPrivateKeyLocation() {
            return privateKeyLocation;
        }

        /**
         * Sets where the private key is.
         *
         * @param privateKeyLocation an unencrypted PKCS#8 PEM file
         */
        public void setPrivateKeyLocation(Resource privateKeyLocation) {
            this.privateKeyLocation = privateKeyLocation;
        }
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
