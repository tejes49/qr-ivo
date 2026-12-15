package io.github.tejes49.qrivo.spring;

import io.github.tejes49.qrivo.core.Payee;
import io.github.tejes49.qrivo.core.PayeeRegistry;
import io.github.tejes49.qrivo.core.QrIvoException;
import io.github.tejes49.qrivo.core.QrOptions;
import io.github.tejes49.qrivo.core.UpiLinkBuilder;
import io.github.tejes49.qrivo.core.UpiLinkSigner;
import io.github.tejes49.qrivo.core.UpiPayment;
import io.github.tejes49.qrivo.core.UpiQrGenerator;
import io.github.tejes49.qrivo.core.UpiValidator;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.Supplier;
import org.springframework.core.io.Resource;

/**
 * The main qr-ivo bean: UPI payment links and QR codes for the default payee in {@code qr-ivo.*}
 * config. Use {@link #forPayee(String)} for any other payee.
 *
 * <pre>{@code
 * String link = qrIvo.link(new BigDecimal("499"), "Order 123");
 * byte[] png  = qrIvo.qrPng(new BigDecimal("499"), "Order 123");
 * String open = qrIvo.link(null, "Donation"); // customer types the amount
 * String ravi = qrIvo.forPayee("painter-ravi").link(new BigDecimal("499"), "Painting");
 * }</pre>
 *
 * <p>Config is checked once, in the constructor: if anything is wrong, a {@link QrIvoException}
 * naming every bad property is thrown, so the application fails at startup. The config is
 * copied, so later changes to {@link QrIvoProperties} have no effect. Thread-safe.
 */
public class QrIvo {

    static final String PREFIX = "qr-ivo.";

    private final Payee payee;
    private final PayeeRegistry registry;
    private final UpiValidator.Limits limits;
    private final QrOptions qrOptions;
    private final UpiLinkSigner signer; // null = links are not signed

    /**
     * Creates the bean from configuration, validating every value. Links are signed if
     * {@code qr-ivo.signing.private-key-location} is set.
     *
     * @param properties the bound {@code qr-ivo.*} properties
     * @throws QrIvoException listing every invalid property, by name
     */
    public QrIvo(QrIvoProperties properties) {
        this(properties, signerFrom(properties));
    }

    /**
     * Creates the bean from configuration with an explicit signer, validating every value. With a
     * signer, every configured payee needs a mode and an org ID.
     *
     * <p><b>Warning:</b> Only enable signing with a key your PSP or bank has registered with NPCI.
     * A signature from an unregistered key can make UPI apps warn about or block the payment,
     * which is worse than an unsigned link. Signing is off by default.
     *
     * @param properties the bound {@code qr-ivo.*} properties; its signing settings are ignored
     * @param signer     signs every link, or {@code null} for unsigned links
     * @throws QrIvoException listing every invalid property, by name
     */
    public QrIvo(QrIvoProperties properties, UpiLinkSigner signer) {
        this(properties, signer, (PayeeRegistry) null);
    }

    /**
     * Creates the bean from configuration with an explicit signer and payee registry, validating
     * every configured value.
     *
     * @param properties the bound {@code qr-ivo.*} properties; its signing settings are ignored
     * @param signer     signs every link, or {@code null} for unsigned links
     * @param registry   where {@link #forPayee(String)} looks payees up, or {@code null} for the
     *                   configured payees
     * @throws QrIvoException listing every invalid property, by name
     */
    public QrIvo(QrIvoProperties properties, UpiLinkSigner signer, PayeeRegistry registry) {
        this(properties, signer, () -> registry);
    }

    /** Asks for the registry only once the config is known to be valid, so all errors come together. */
    QrIvo(QrIvoProperties properties, UpiLinkSigner signer, Supplier<PayeeRegistry> registrySource) {
        List<String> errors = new ArrayList<>();
        List<String> limitErrors = new ArrayList<>();
        UpiValidator.Limits resolved = resolveLimits(properties, limitErrors);
        String defaultId = PayeeConfig.defaultId(properties, errors);
        Map<String, Payee> configured =
                PayeeConfig.read(properties, defaultId, resolved, signer != null, errors);
        errors.addAll(limitErrors);

        QrIvoProperties.Qr qr = properties.getQr();
        check(errors, "qr.size", () -> QrOptions.ofSize(qr.getSize()));
        check(errors, "qr.margin", () -> QrOptions.defaults().withMargin(qr.getMargin()));
        check(errors, "qr.error-correction",
                () -> QrOptions.defaults().withErrorCorrection(qr.getErrorCorrection()));
        throwIfAny(errors);

        PayeeRegistry custom = registrySource.get();
        this.registry = custom != null ? custom : new ConfigPayeeRegistry(configured);
        this.limits = resolved;
        this.signer = signer;
        this.qrOptions = new QrOptions(qr.getSize(), qr.getMargin(), qr.getErrorCorrection());
        this.payee = configured.containsKey(defaultId)
                ? configured.get(defaultId) : defaultFromRegistry(properties, defaultId);
    }

    /** The same settings, for another payee. */
    private QrIvo(QrIvo base, Payee payee) {
        this.payee = payee;
        this.registry = base.registry;
        this.limits = base.limits;
        this.signer = base.signer;
        this.qrOptions = base.qrOptions;
    }

    private Payee defaultFromRegistry(QrIvoProperties properties, String defaultId) {
        List<String> errors = new ArrayList<>();
        Optional<Payee> found = registry.find(defaultId);
        if (found.isPresent()) {
            prefixed(errors, "default-payee", registryPayeeErrors(found.get()));
            PayeeConfig.rejectUnusedTopLevel(properties, errors);
        } else {
            errors.add(PREFIX + "default-payee: Unknown payee '" + defaultId + "'");
        }
        throwIfAny(errors);
        return found.get();
    }

    // ---- Other payees ----

    /**
     * Returns a {@code QrIvo} for another payee, with the same limits, QR options and signer.
     * Cheap: call it for every payment, so changes in your own {@link PayeeRegistry} are picked up.
     *
     * @param id the payee's ID, from {@code qr-ivo.payees} or your {@link PayeeRegistry}
     * @return links and QR codes for that payee
     * @throws QrIvoException if there is no such payee, or your registry returned one that breaks the
     *                        limits or lacks what signing needs
     */
    public QrIvo forPayee(String id) {
        return findPayee(id).orElseThrow(() -> new QrIvoException("Unknown payee '" + id + "'"));
    }

    /**
     * Like {@link #forPayee(String)}, but returns empty if there is no such payee.
     *
     * @param id the payee's ID
     * @return links and QR codes for that payee, or empty
     * @throws QrIvoException if your registry returned a payee that breaks the limits or lacks what
     *                        signing needs
     */
    public Optional<QrIvo> findPayee(String id) {
        if (id == null || id.isBlank()) {
            return Optional.empty();
        }
        return registry.find(id).map(found -> {
            List<String> errors = registryPayeeErrors(found);
            if (!errors.isEmpty()) {
                throw new QrIvoException("Invalid payee '" + id + "'", errors);
            }
            return new QrIvo(this, found);
        });
    }

    /** Payees from an app's own registry can't be checked at startup, so they are checked when used. */
    private List<String> registryPayeeErrors(Payee found) {
        List<String> errors = new ArrayList<>(UpiValidator.payeeErrors(found, limits));
        if (signer != null && (found.mode() == null || found.orgId() == null)) {
            errors.add("Signed links need mode (e.g. 05) and orgid");
        }
        return errors;
    }

    // ---- Quick methods: payee from config, just amount + note ----

    /**
     * Builds a {@code upi://pay?...} link.
     *
     * @param amount amount in rupees, or {@code null} to let the customer type it
     * @param note   note shown to the customer, or {@code null}
     * @return the payment link
     * @throws QrIvoException if the amount or note is invalid
     */
    public String link(BigDecimal amount, String note) {
        return link(payment(amount, note));
    }

    /**
     * Builds a QR code PNG using the configured {@code qr-ivo.qr.*} options.
     *
     * @param amount amount in rupees, or {@code null} to let the customer type it
     * @param note   note shown to the customer, or {@code null}
     * @return PNG bytes
     * @throws QrIvoException if the amount or note is invalid
     */
    public byte[] qrPng(BigDecimal amount, String note) {
        return qrPng(payment(amount, note));
    }

    /**
     * Builds a QR code SVG using the configured {@code qr-ivo.qr.*} options.
     *
     * @param amount amount in rupees, or {@code null} to let the customer type it
     * @param note   note shown to the customer, or {@code null}
     * @return the SVG document
     * @throws QrIvoException if the amount or note is invalid
     */
    public String qrSvg(BigDecimal amount, String note) {
        return qrSvg(payment(amount, note));
    }

    // ---- Full control ----

    /**
     * Starts a payment with everything known about the payee, and the limits, already set. If the
     * payee has a mode, org ID, merchant ID, store ID or terminal ID (always the case with signing), a
     * transaction ref is required, so use this instead of the quick amount-and-note methods.
     *
     * @return a builder; set amount, note, transaction ref, then call {@code build()}
     */
    public UpiPayment.Builder payment() {
        return UpiPayment.builder()
                .payeeVpa(payee.vpa())
                .payeeName(payee.name())
                .merchantCode(payee.merchantCode())
                .mode(payee.mode())
                .orgId(payee.orgId())
                .merchantId(payee.merchantId())
                .storeId(payee.storeId())
                .terminalId(payee.terminalId())
                .limits(limits);
    }

    /**
     * Builds the link for a payment, after checking it against the configured limits. The link is
     * signed if a {@link UpiLinkSigner} is configured. The money goes to the payee in {@code payment},
     * so build it with {@link #payment()} of the same {@code QrIvo}.
     *
     * @param payment the payment, usually from {@link #payment()}
     * @return the payment link
     * @throws QrIvoException if the payment breaks the configured limits
     */
    public String link(UpiPayment payment) {
        UpiValidator.validate(payment, limits);
        return signer != null ? UpiLinkBuilder.build(payment, signer) : UpiLinkBuilder.build(payment);
    }

    /**
     * Builds a QR code PNG for a payment using the configured {@code qr-ivo.qr.*} options.
     *
     * @param payment the payment, usually from {@link #payment()}
     * @return PNG bytes
     * @throws QrIvoException if the payment breaks the configured limits
     */
    public byte[] qrPng(UpiPayment payment) {
        return qrPng(payment, qrOptions);
    }

    /**
     * Builds a QR code PNG for a payment with explicit options.
     *
     * @param payment the payment, usually from {@link #payment()}
     * @param options size, margin and error correction
     * @return PNG bytes
     * @throws QrIvoException if the payment breaks the configured limits or does not fit the size
     */
    public byte[] qrPng(UpiPayment payment, QrOptions options) {
        return UpiQrGenerator.png(link(payment), options);
    }

    /**
     * Builds a QR code SVG for a payment using the configured {@code qr-ivo.qr.*} options.
     *
     * @param payment the payment, usually from {@link #payment()}
     * @return the SVG document
     * @throws QrIvoException if the payment breaks the configured limits
     */
    public String qrSvg(UpiPayment payment) {
        return qrSvg(payment, qrOptions);
    }

    /**
     * Builds a QR code SVG for a payment with explicit options.
     *
     * @param payment the payment, usually from {@link #payment()}
     * @param options size, margin and error correction
     * @return the SVG document
     * @throws QrIvoException if the payment breaks the configured limits or does not fit the size
     */
    public String qrSvg(UpiPayment payment, QrOptions options) {
        return UpiQrGenerator.svg(link(payment), options);
    }

    /**
     * Returns the QR options from {@code qr-ivo.qr.*}.
     *
     * @return the configured QR options
     */
    public QrOptions qrOptions() {
        return qrOptions;
    }

    /**
     * Returns the validation limits in effect: the {@code qr-ivo.limits.profile}, with any single
     * limits from config applied on top.
     *
     * @return the configured limits
     */
    public UpiValidator.Limits limits() {
        return limits;
    }

    private UpiPayment payment(BigDecimal amount, String note) {
        return payment().amount(amount).note(note).build();
    }

    private static UpiLinkSigner signerFrom(QrIvoProperties properties) {
        Resource location = properties.getSigning().getPrivateKeyLocation();
        return location != null ? SigningKeyLoader.load(location) : null;
    }

    /**
     * Starts from the profile, then applies the old 0.1.0 properties, then {@code limits.*}, so the
     * most specific setting wins. Each value is applied on its own so every error names its property.
     */
    @SuppressWarnings("deprecation") // the 0.1.0 properties must keep working
    static UpiValidator.Limits resolveLimits(QrIvoProperties properties, List<String> errors) {
        QrIvoProperties.Limits config = properties.getLimits();
        UpiValidator.Limits limits = config.getProfile().toLimits();
        limits = override(errors, "max-amount", limits, properties.getMaxAmount(),
                UpiValidator.Limits::withMaxAmount);
        limits = override(errors, "note-max-length", limits, properties.noteMaxLengthIfSet(),
                UpiValidator.Limits::withNoteMaxLength);
        limits = override(errors, "limits.max-amount", limits, config.getMaxAmount(),
                UpiValidator.Limits::withMaxAmount);
        limits = override(errors, "limits.note-max-length", limits, config.getNoteMaxLength(),
                UpiValidator.Limits::withNoteMaxLength);
        limits = override(errors, "limits.payee-name-max-length", limits, config.getPayeeNameMaxLength(),
                UpiValidator.Limits::withPayeeNameMaxLength);
        limits = override(errors, "limits.transaction-ref-max-length", limits, config.getTransactionRefMaxLength(),
                UpiValidator.Limits::withTransactionRefMaxLength);
        limits = override(errors, "limits.transaction-id-max-length", limits, config.getTransactionIdMaxLength(),
                UpiValidator.Limits::withTransactionIdMaxLength);
        limits = override(errors, "limits.reference-url-max-length", limits, config.getReferenceUrlMaxLength(),
                UpiValidator.Limits::withReferenceUrlMaxLength);
        limits = override(errors, "limits.merchant-id-max-length", limits, config.getMerchantIdMaxLength(),
                UpiValidator.Limits::withMerchantIdMaxLength);
        return limits;
    }

    /** Applies one configured value; if it is unset or invalid, returns the limits unchanged. */
    private static <T> UpiValidator.Limits override(
            List<String> errors, String property, UpiValidator.Limits limits, T value,
            BiFunction<UpiValidator.Limits, T, UpiValidator.Limits> with) {
        if (value == null) {
            return limits;
        }
        try {
            return with.apply(limits, value);
        } catch (QrIvoException e) {
            prefixed(errors, property, e.getErrors());
            return limits;
        }
    }

    private static void throwIfAny(List<String> errors) {
        if (!errors.isEmpty()) {
            throw new QrIvoException("Invalid qr-ivo configuration", errors);
        }
    }

    static void prefixed(List<String> errors, String property, List<String> messages) {
        messages.forEach(m -> errors.add(PREFIX + property + ": " + m));
    }

    private static void check(List<String> errors, String property, Supplier<?> construct) {
        try {
            construct.get();
        } catch (QrIvoException e) {
            prefixed(errors, property, e.getErrors());
        }
    }
}
