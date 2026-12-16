package io.github.tejes49.qrivo.spring;

import io.github.tejes49.qrivo.core.QrOptions;
import io.github.tejes49.qrivo.core.UpiValidator;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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

    /**
     * Payee UPI ID (VPA) that receives payments, e.g. shop@okaxis. Required, unless you use
     * qr-ivo.payees. This payee has the ID "default".
     */
    private String payeeVpa;

    /** Payee name shown to the customer in their UPI app. Required with payee-vpa. */
    private String payeeName;

    /** 4-digit merchant category code of the default payee. Only for merchant UPI accounts. */
    private String merchantCode;

    /**
     * 2-digit UPI mode of the default payee's links, e.g. 05 (secure intent). Required when links are signed.
     * When set, every payment needs a transaction ref.
     */
    private String mode;

    /**
     * 6-digit organisation ID of the default payee. Required when links are signed. When set, every
     * payment needs a transaction ref.
     */
    private String orgId;

    /**
     * ID of the payee used when none is named. Defaults to "default", or to the only payee if there
     * is just one.
     */
    private String defaultPayee;

    /** Payees by ID, for apps that collect money for more than one. */
    private Map<String, PayeeSettings> payees = new LinkedHashMap<>();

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

    /** Payment tracking settings. Needs the qr-ivo-payments dependency. */
    private final Payments payments = new Payments();

    /** Razorpay settings. Needs the qr-ivo-razorpay dependency. */
    private final Razorpay razorpay = new Razorpay();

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
     * Returns the UPI mode of the default payee.
     *
     * @return the UPI mode, or {@code null}
     */
    public String getMode() {
        return mode;
    }

    /**
     * Sets the UPI mode of the default payee.
     *
     * @param mode 2 digits, e.g. {@code 05}
     */
    public void setMode(String mode) {
        this.mode = mode;
    }

    /**
     * Returns the organisation ID of the default payee.
     *
     * @return the organisation ID, or {@code null}
     */
    public String getOrgId() {
        return orgId;
    }

    /**
     * Sets the organisation ID of the default payee.
     *
     * @param orgId 6 digits
     */
    public void setOrgId(String orgId) {
        this.orgId = orgId;
    }

    /**
     * Returns the ID of the default payee.
     *
     * @return the ID, or {@code null} if not set
     */
    public String getDefaultPayee() {
        return defaultPayee;
    }

    /**
     * Sets the ID of the default payee.
     *
     * @param defaultPayee an ID from {@code qr-ivo.payees} or your own payee registry
     */
    public void setDefaultPayee(String defaultPayee) {
        this.defaultPayee = defaultPayee;
    }

    /**
     * Returns the payees by ID.
     *
     * @return the payees; never {@code null}
     */
    public Map<String, PayeeSettings> getPayees() {
        return payees;
    }

    /**
     * Sets the payees by ID.
     *
     * @param payees the payees
     */
    public void setPayees(Map<String, PayeeSettings> payees) {
        this.payees = payees != null ? payees : new LinkedHashMap<>();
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
     * Returns the payment tracking settings.
     *
     * @return the payment settings
     */
    public Payments getPayments() {
        return payments;
    }

    /**
     * Returns the Razorpay settings.
     *
     * @return the Razorpay settings
     */
    public Razorpay getRazorpay() {
        return razorpay;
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

    /** One payee ({@code qr-ivo.payees.<id>.*}). */
    public static class PayeeSettings {

        /** UPI ID that receives the money, e.g. shop@okaxis. Required. */
        private String vpa;

        /** Name shown to the customer in their UPI app. Required. */
        private String name;

        /** 4-digit merchant category code. */
        private String merchantCode;

        /** 2-digit UPI mode, e.g. 05. Required when links are signed. */
        private String mode;

        /** 6-digit organisation ID. Required when links are signed. */
        private String orgId;

        /** Merchant ID: letters and digits. */
        private String merchantId;

        /** Store ID: letters and digits. */
        private String storeId;

        /** Terminal ID: letters and digits. */
        private String terminalId;

        /** Creates empty payee settings. */
        public PayeeSettings() {
        }

        /**
         * Returns the UPI ID.
         *
         * @return the UPI ID, or {@code null} if not set
         */
        public String getVpa() {
            return vpa;
        }

        /**
         * Sets the UPI ID.
         *
         * @param vpa the UPI ID
         */
        public void setVpa(String vpa) {
            this.vpa = vpa;
        }

        /**
         * Returns the payee name.
         *
         * @return the payee name, or {@code null} if not set
         */
        public String getName() {
            return name;
        }

        /**
         * Sets the payee name.
         *
         * @param name the payee name
         */
        public void setName(String name) {
            this.name = name;
        }

        /**
         * Returns the merchant category code.
         *
         * @return the merchant category code, or {@code null} if not set
         */
        public String getMerchantCode() {
            return merchantCode;
        }

        /**
         * Sets the merchant category code.
         *
         * @param merchantCode the merchant category code
         */
        public void setMerchantCode(String merchantCode) {
            this.merchantCode = merchantCode;
        }

        /**
         * Returns the UPI mode.
         *
         * @return the UPI mode, or {@code null} if not set
         */
        public String getMode() {
            return mode;
        }

        /**
         * Sets the UPI mode.
         *
         * @param mode the UPI mode
         */
        public void setMode(String mode) {
            this.mode = mode;
        }

        /**
         * Returns the organisation ID.
         *
         * @return the organisation ID, or {@code null} if not set
         */
        public String getOrgId() {
            return orgId;
        }

        /**
         * Sets the organisation ID.
         *
         * @param orgId the organisation ID
         */
        public void setOrgId(String orgId) {
            this.orgId = orgId;
        }

        /**
         * Returns the merchant ID.
         *
         * @return the merchant ID, or {@code null} if not set
         */
        public String getMerchantId() {
            return merchantId;
        }

        /**
         * Sets the merchant ID.
         *
         * @param merchantId the merchant ID
         */
        public void setMerchantId(String merchantId) {
            this.merchantId = merchantId;
        }

        /**
         * Returns the store ID.
         *
         * @return the store ID, or {@code null} if not set
         */
        public String getStoreId() {
            return storeId;
        }

        /**
         * Sets the store ID.
         *
         * @param storeId the store ID
         */
        public void setStoreId(String storeId) {
            this.storeId = storeId;
        }

        /**
         * Returns the terminal ID.
         *
         * @return the terminal ID, or {@code null} if not set
         */
        public String getTerminalId() {
            return terminalId;
        }

        /**
         * Sets the terminal ID.
         *
         * @param terminalId the terminal ID
         */
        public void setTerminalId(String terminalId) {
            this.terminalId = terminalId;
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

        /** Whether to expose any qr-ivo endpoints, payments and webhook included (servlet web apps only). */
        private boolean enabled = true;

        /** Base path of the endpoints. */
        private String basePath = "/qr-ivo";

        /** Largest QR size, in pixels, the endpoint will generate. */
        private int maxSize = 1000;

        /**
         * IDs the endpoint's "payee" parameter may name. Unset means every payee. Requests without
         * the parameter always use the default payee.
         */
        private List<String> allowedPayees;

        /** The /qr and /link endpoints. */
        private final DirectLinks directLinks = new DirectLinks();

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

        /**
         * Returns the payee IDs a request may name.
         *
         * @return the IDs, or {@code null} for every payee
         */
        public List<String> getAllowedPayees() {
            return allowedPayees;
        }

        /**
         * Sets the payee IDs a request may name.
         *
         * @param allowedPayees the IDs, or {@code null} for every payee
         */
        public void setAllowedPayees(List<String> allowedPayees) {
            this.allowedPayees = allowedPayees;
        }

        /**
         * Returns the settings of the {@code /qr} and {@code /link} endpoints.
         *
         * @return the direct link settings
         */
        public DirectLinks getDirectLinks() {
            return directLinks;
        }
    }

    /** Settings of the {@code /qr} and {@code /link} endpoints ({@code qr-ivo.web.direct-links.*}). */
    public static class DirectLinks {

        /**
         * Whether to expose the /qr and /link endpoints, whose payments go straight to the UPI ID and are
         * never confirmed. Default: true without Razorpay, false with it. The payment and webhook
         * endpoints are not affected.
         */
        private Boolean enabled;

        /** Creates direct link settings with default values. */
        public DirectLinks() {
        }

        /**
         * Returns whether the endpoints are enabled.
         *
         * @return the setting, or {@code null} if it isn't set: then on without Razorpay, off with it
         */
        public Boolean getEnabled() {
            return enabled;
        }

        /**
         * Sets whether the endpoints are enabled.
         *
         * @param enabled {@code true}, {@code false}, or {@code null} for the default
         */
        public void setEnabled(Boolean enabled) {
            this.enabled = enabled;
        }
    }

    /** Where payment requests are kept ({@code qr-ivo.payments.store}). */
    public enum StoreType {

        /** In memory: lost on restart, and not shared between servers. Only for tests and demos. */
        MEMORY,

        /** In the app's database, through its {@code DataSource}. Create the tables first. */
        JDBC
    }

    /** Payment tracking settings ({@code qr-ivo.payments.*}). */
    public static class Payments {

        /** Track payment requests: PaymentService, the payment endpoints and the scheduler. */
        private boolean enabled;

        /** Where payment requests are kept: memory (tests and demos only) or jdbc. */
        private StoreType store = StoreType.MEMORY;

        /**
         * How long a payment request can be paid. With Razorpay it must be longer than
         * qr-ivo.razorpay.close-by.
         */
        private Duration expiry = Duration.ofMinutes(35);

        /** Letters and digits put in front of every payment reference, e.g. BK. */
        private String referencePrefix = "";

        /**
         * Run the background jobs: expire overdue requests, call failed listeners again and ask the
         * gateway about missed webhooks. Turn it off to run them from your own scheduler.
         */
        private boolean schedulerEnabled = true;

        /** Creates the settings with their default values. */
        public Payments() {
        }

        /**
         * Returns whether payment tracking is on.
         *
         * @return {@code true} if on
         */
        public boolean isEnabled() {
            return enabled;
        }

        /**
         * Turns payment tracking on or off.
         *
         * @param enabled {@code true} to turn it on
         */
        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        /**
         * Returns where payment requests are kept.
         *
         * @return the store type
         */
        public StoreType getStore() {
            return store;
        }

        /**
         * Sets where payment requests are kept.
         *
         * @param store the store type
         */
        public void setStore(StoreType store) {
            this.store = store;
        }

        /**
         * Returns how long a payment request can be paid.
         *
         * @return the expiry
         */
        public Duration getExpiry() {
            return expiry;
        }

        /**
         * Sets how long a payment request can be paid.
         *
         * @param expiry the expiry
         */
        public void setExpiry(Duration expiry) {
            this.expiry = expiry;
        }

        /**
         * Returns the reference prefix.
         *
         * @return the prefix, possibly empty
         */
        public String getReferencePrefix() {
            return referencePrefix;
        }

        /**
         * Sets the reference prefix.
         *
         * @param referencePrefix letters and digits, or empty
         */
        public void setReferencePrefix(String referencePrefix) {
            this.referencePrefix = referencePrefix;
        }

        /**
         * Returns whether the background jobs run.
         *
         * @return {@code true} if they run
         */
        public boolean isSchedulerEnabled() {
            return schedulerEnabled;
        }

        /**
         * Turns the background jobs on or off.
         *
         * @param schedulerEnabled {@code true} to run them
         */
        public void setSchedulerEnabled(boolean schedulerEnabled) {
            this.schedulerEnabled = schedulerEnabled;
        }
    }

    /**
     * Razorpay settings ({@code qr-ivo.razorpay.*}). Set the three secrets from environment variables
     * or a secret store, never in a committed file.
     */
    public static class Razorpay {

        /** Give every payment request a Razorpay QR code. Needs qr-ivo.payments.enabled=true. */
        private boolean enabled;

        /** API key ID, e.g. rzp_test_... Set it from an environment variable. */
        private String keyId;

        /** API key secret. Set it from an environment variable; never commit it. */
        private String keySecret;

        /**
         * Webhook secret from Razorpay's dashboard. Not the key secret; test and live mode have
         * their own. Set it from an environment variable; never commit it.
         */
        private String webhookSecret;

        /** How long a Razorpay QR code can be paid, from 3 minutes to 2 hours. */
        private Duration closeBy = Duration.ofMinutes(30);

        /** How often Razorpay is asked about pending payments, in case a webhook was missed. */
        private Duration pollInterval = Duration.ofMinutes(2);

        /** Razorpay's API address. Only change it for tests: https, or http on localhost. */
        private String baseUrl = "https://api.razorpay.com";

        /** Creates the settings with their default values. */
        public Razorpay() {
        }

        /**
         * Returns whether Razorpay is on.
         *
         * @return {@code true} if on
         */
        public boolean isEnabled() {
            return enabled;
        }

        /**
         * Turns Razorpay on or off.
         *
         * @param enabled {@code true} to turn it on
         */
        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        /**
         * Returns the API key ID.
         *
         * @return the key ID, or {@code null}
         */
        public String getKeyId() {
            return keyId;
        }

        /**
         * Sets the API key ID.
         *
         * @param keyId the key ID
         */
        public void setKeyId(String keyId) {
            this.keyId = keyId;
        }

        /**
         * Returns the API key secret.
         *
         * @return the key secret, or {@code null}
         */
        public String getKeySecret() {
            return keySecret;
        }

        /**
         * Sets the API key secret.
         *
         * @param keySecret the key secret
         */
        public void setKeySecret(String keySecret) {
            this.keySecret = keySecret;
        }

        /**
         * Returns the webhook secret.
         *
         * @return the webhook secret, or {@code null}
         */
        public String getWebhookSecret() {
            return webhookSecret;
        }

        /**
         * Sets the webhook secret.
         *
         * @param webhookSecret the webhook secret
         */
        public void setWebhookSecret(String webhookSecret) {
            this.webhookSecret = webhookSecret;
        }

        /**
         * Returns how long a Razorpay QR code can be paid.
         *
         * @return the close-by time
         */
        public Duration getCloseBy() {
            return closeBy;
        }

        /**
         * Sets how long a Razorpay QR code can be paid.
         *
         * @param closeBy from 3 minutes to 2 hours
         */
        public void setCloseBy(Duration closeBy) {
            this.closeBy = closeBy;
        }

        /**
         * Returns how often Razorpay is asked about pending payments.
         *
         * @return the poll interval
         */
        public Duration getPollInterval() {
            return pollInterval;
        }

        /**
         * Sets how often Razorpay is asked about pending payments.
         *
         * @param pollInterval the poll interval
         */
        public void setPollInterval(Duration pollInterval) {
            this.pollInterval = pollInterval;
        }

        /**
         * Returns Razorpay's API address.
         *
         * @return the base URL
         */
        public String getBaseUrl() {
            return baseUrl;
        }

        /**
         * Sets Razorpay's API address, e.g. a fake server in tests.
         *
         * @param baseUrl an https address, or http on localhost
         */
        public void setBaseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
        }
    }
}
