package io.github.tejes49.qrivo.core;

import java.math.BigDecimal;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * All validation rules for a UPI payment, in one place.
 *
 * <p>Every rule is checked and <b>all</b> problems are reported together in one
 * {@link QrIvoException}, not just the first one.
 *
 * <p>The length limits ({@link #MAX_NAME_LENGTH}, {@link #DEFAULT_NOTE_MAX_LENGTH},
 * {@link #MAX_REF_LENGTH}) are <b>conservative defaults</b>, not values quoted from NPCI's
 * UPI linking specification. They are chosen so that links work in common UPI apps
 * (verified with real ₹1 payments in GPay and PhonePe). Apps may still shorten long
 * names or notes on screen. Every length limit can be changed through {@link Limits} or
 * {@code qr-ivo.limits.*}; {@link #ABSOLUTE_MAX_AMOUNT} can't be.
 */
public final class UpiValidator {

    /** Allowed UPI ID (VPA) format: {@code name@bank}. */
    public static final Pattern VPA_PATTERN =
            Pattern.compile("^[a-zA-Z0-9._-]{2,256}@[a-zA-Z0-9]{2,64}$");

    /** Default maximum payee name length, in characters. A conservative default, not an NPCI value. */
    public static final int MAX_NAME_LENGTH = 99;

    /**
     * Default maximum note length, in characters. A conservative default, not an NPCI value;
     * change it with {@link Limits#withNoteMaxLength(int)} or {@code qr-ivo.limits.note-max-length}.
     */
    public static final int DEFAULT_NOTE_MAX_LENGTH = 50;

    /** Default maximum transaction reference length, in characters. A conservative default, not an NPCI value. */
    public static final int MAX_REF_LENGTH = 35;

    /** Default maximum transaction ID length, in characters. A conservative default, not an NPCI value. */
    public static final int MAX_TRANSACTION_ID_LENGTH = 35;

    /** Default maximum reference URL length, in characters. A conservative default, not an NPCI value. */
    public static final int MAX_REFERENCE_URL_LENGTH = 256;

    /**
     * Default maximum length of the merchant, store and terminal IDs, in characters.
     * A conservative default, not an NPCI value.
     */
    public static final int MAX_MERCHANT_ID_LENGTH = 20;

    /** Maximum number of decimal places in an amount (paise). */
    public static final int MAX_AMOUNT_DECIMALS = 2;

    /**
     * Hard upper limit for any amount, whatever {@link Limits#maxAmount()} says: just under
     * ₹10 crore, far above any real UPI limit. It only exists to reject absurd input such as
     * {@code 1E+999999999}, which would otherwise take gigabytes of memory to format.
     */
    public static final BigDecimal ABSOLUTE_MAX_AMOUNT = new BigDecimal("99999999.99");

    private static final Pattern REF_PATTERN = Pattern.compile("^[A-Za-z0-9_-]+$");
    private static final Pattern MERCHANT_CODE_PATTERN = Pattern.compile("^[0-9]{4}$");
    private static final Pattern TWO_DIGITS = Pattern.compile("^[0-9]{2}$");
    private static final Pattern SIX_DIGITS = Pattern.compile("^[0-9]{6}$");
    private static final Pattern PAYEE_ID_PATTERN = Pattern.compile("^[A-Za-z0-9._-]{1,64}$");
    private static final Pattern ALPHANUMERIC = Pattern.compile("^[A-Za-z0-9]+$");

    private static final int LENIENT_NOTE_MAX_LENGTH = 80;

    private UpiValidator() {
    }

    /**
     * Configurable limits used during validation. Start from a profile ({@link #defaults()},
     * {@link #strict()} or {@link #lenient()}) and change single values with the
     * {@code with...} methods.
     *
     * <p>No limit here can switch off {@link UpiValidator#ABSOLUTE_MAX_AMOUNT}.
     *
     * @param maxAmount               the largest allowed amount, or {@code null} for no upper limit
     * @param noteMaxLength           the longest allowed note, in characters; must be at least 1
     * @param payeeNameMaxLength      the longest allowed payee name, in characters; must be at least 1
     * @param transactionRefMaxLength the longest allowed transaction ref, in characters; must be at least 1
     * @param transactionIdMaxLength  the longest allowed transaction ID, in characters; must be at least 1
     * @param referenceUrlMaxLength   the longest allowed reference URL, in characters; must be at least 1
     * @param merchantIdMaxLength     the longest allowed merchant, store or terminal ID, in characters; must be at least 1
     */
    public record Limits(
            BigDecimal maxAmount,
            int noteMaxLength,
            int payeeNameMaxLength,
            int transactionRefMaxLength,
            int transactionIdMaxLength,
            int referenceUrlMaxLength,
            int merchantIdMaxLength) {

        /**
         * Checks the limits themselves.
         *
         * @throws QrIvoException if {@code maxAmount} is not positive or any length is below 1
         */
        public Limits {
            List<String> errors = new ArrayList<>();
            if (maxAmount != null && maxAmount.signum() <= 0) {
                errors.add("Max amount must be greater than 0, but was " + display(maxAmount));
            }
            checkMaxLength("Note", noteMaxLength, errors);
            checkMaxLength("Payee name", payeeNameMaxLength, errors);
            checkMaxLength("Transaction ref", transactionRefMaxLength, errors);
            checkMaxLength("Transaction ID", transactionIdMaxLength, errors);
            checkMaxLength("Reference URL", referenceUrlMaxLength, errors);
            checkMaxLength("Merchant ID", merchantIdMaxLength, errors);
            if (!errors.isEmpty()) {
                throw new QrIvoException(errors);
            }
        }

        /**
         * Creates limits with only the values that existed in 0.1.0; the others get their defaults.
         *
         * @param maxAmount     the largest allowed amount, or {@code null} for no upper limit
         * @param noteMaxLength the longest allowed note, in characters; must be at least 1
         * @throws QrIvoException if {@code maxAmount} is not positive or {@code noteMaxLength} is below 1
         */
        public Limits(BigDecimal maxAmount, int noteMaxLength) {
            this(maxAmount, noteMaxLength, MAX_NAME_LENGTH, MAX_REF_LENGTH,
                    MAX_TRANSACTION_ID_LENGTH, MAX_REFERENCE_URL_LENGTH, MAX_MERCHANT_ID_LENGTH);
        }

        /**
         * Returns the default limits. Currently the same as {@link #strict()}.
         *
         * @return the default limits
         */
        public static Limits defaults() {
            return strict();
        }

        /**
         * Returns the strict limits, which are the 0.1.0 values: no maximum amount, notes up to
         * {@value UpiValidator#DEFAULT_NOTE_MAX_LENGTH} characters, names up to
         * {@value UpiValidator#MAX_NAME_LENGTH} and refs up to {@value UpiValidator#MAX_REF_LENGTH}.
         *
         * @return the strict limits
         */
        public static Limits strict() {
            return new Limits(null, DEFAULT_NOTE_MAX_LENGTH);
        }

        /**
         * Returns the lenient limits: like {@link #strict()}, but notes may have up to 80 characters.
         * Some UPI apps may shorten or reject notes that long.
         *
         * @return the lenient limits
         */
        public static Limits lenient() {
            return new Limits(null, LENIENT_NOTE_MAX_LENGTH);
        }

        /**
         * Returns a copy of these limits with a different maximum amount.
         *
         * @param maxAmount the largest allowed amount, or {@code null} for no upper limit
         * @return new limits
         */
        public Limits withMaxAmount(BigDecimal maxAmount) {
            return new Limits(maxAmount, noteMaxLength, payeeNameMaxLength, transactionRefMaxLength,
                    transactionIdMaxLength, referenceUrlMaxLength, merchantIdMaxLength);
        }

        /**
         * Returns a copy of these limits with a different maximum note length.
         *
         * @param noteMaxLength the longest allowed note, in characters
         * @return new limits
         */
        public Limits withNoteMaxLength(int noteMaxLength) {
            return new Limits(maxAmount, noteMaxLength, payeeNameMaxLength, transactionRefMaxLength,
                    transactionIdMaxLength, referenceUrlMaxLength, merchantIdMaxLength);
        }

        /**
         * Returns a copy of these limits with a different maximum payee name length.
         *
         * @param payeeNameMaxLength the longest allowed payee name, in characters
         * @return new limits
         */
        public Limits withPayeeNameMaxLength(int payeeNameMaxLength) {
            return new Limits(maxAmount, noteMaxLength, payeeNameMaxLength, transactionRefMaxLength,
                    transactionIdMaxLength, referenceUrlMaxLength, merchantIdMaxLength);
        }

        /**
         * Returns a copy of these limits with a different maximum transaction ref length.
         *
         * @param transactionRefMaxLength the longest allowed transaction ref, in characters
         * @return new limits
         */
        public Limits withTransactionRefMaxLength(int transactionRefMaxLength) {
            return new Limits(maxAmount, noteMaxLength, payeeNameMaxLength, transactionRefMaxLength,
                    transactionIdMaxLength, referenceUrlMaxLength, merchantIdMaxLength);
        }

        /**
         * Returns a copy of these limits with a different maximum transaction ID length.
         *
         * @param transactionIdMaxLength the longest allowed transaction ID, in characters
         * @return new limits
         */
        public Limits withTransactionIdMaxLength(int transactionIdMaxLength) {
            return new Limits(maxAmount, noteMaxLength, payeeNameMaxLength, transactionRefMaxLength,
                    transactionIdMaxLength, referenceUrlMaxLength, merchantIdMaxLength);
        }

        /**
         * Returns a copy of these limits with a different maximum reference URL length.
         *
         * @param referenceUrlMaxLength the longest allowed reference URL, in characters
         * @return new limits
         */
        public Limits withReferenceUrlMaxLength(int referenceUrlMaxLength) {
            return new Limits(maxAmount, noteMaxLength, payeeNameMaxLength, transactionRefMaxLength,
                    transactionIdMaxLength, referenceUrlMaxLength, merchantIdMaxLength);
        }

        /**
         * Returns a copy of these limits with a different maximum merchant, store or terminal ID length.
         *
         * @param merchantIdMaxLength the longest allowed merchant, store or terminal ID, in characters
         * @return new limits
         */
        public Limits withMerchantIdMaxLength(int merchantIdMaxLength) {
            return new Limits(maxAmount, noteMaxLength, payeeNameMaxLength, transactionRefMaxLength,
                    transactionIdMaxLength, referenceUrlMaxLength, merchantIdMaxLength);
        }

        /** Limits that never reject anything on their own: no max amount, no length caps. */
        static Limits structuralOnly() {
            int none = Integer.MAX_VALUE;
            return new Limits(null, none, none, none, none, none, none);
        }

        private static void checkMaxLength(String field, int maxLength, List<String> errors) {
            if (maxLength < 1) {
                errors.add(field + " max length must be at least 1, but was " + maxLength);
            }
        }
    }

    /**
     * Validates a payment with the {@linkplain Limits#defaults() default limits}.
     *
     * @param payment the payment to check
     * @throws QrIvoException listing every problem found
     */
    public static void validate(UpiPayment payment) {
        validate(payment, Limits.defaults());
    }

    /**
     * Validates a payment with the given limits.
     *
     * @param payment the payment to check
     * @param limits  the limits to apply
     * @throws QrIvoException listing every problem found
     */
    public static void validate(UpiPayment payment, Limits limits) {
        throwIfAny(errors(payment, limits));
    }

    /**
     * Returns every problem with a payment, without throwing.
     *
     * @param payment the payment to check
     * @param limits  the limits to apply
     * @return the error messages; empty if the payment is valid
     */
    public static List<String> errors(UpiPayment payment, Limits limits) {
        if (payment == null) {
            return List.of("Payment must not be null");
        }
        return errors(payment.payeeVpa(), payment.payeeName(), payment.amount(), payment.note(),
                payment.transactionRef(), payment.merchantCode(), payment.transactionId(),
                payment.referenceUrl(), payment.minimumAmount(), payment.mode(), payment.purpose(),
                payment.orgId(), payment.merchantId(), payment.storeId(), payment.terminalId(), limits);
    }

    /**
     * Checks only the payee UPI ID. Useful for validating configuration field by field.
     *
     * @param payeeVpa the UPI ID to check
     * @return the error messages; empty if valid
     */
    public static List<String> payeeVpaErrors(String payeeVpa) {
        List<String> errors = new ArrayList<>();
        checkVpa(payeeVpa, errors);
        return errors;
    }

    /**
     * Checks only the payee name, with the {@linkplain Limits#defaults() default limits}.
     * Useful for validating configuration field by field.
     *
     * @param payeeName the name to check
     * @return the error messages; empty if valid
     */
    public static List<String> payeeNameErrors(String payeeName) {
        return payeeNameErrors(payeeName, Limits.defaults());
    }

    /**
     * Checks only the payee name, with the given limits.
     *
     * @param payeeName the name to check
     * @param limits    the limits to apply
     * @return the error messages; empty if valid
     */
    public static List<String> payeeNameErrors(String payeeName, Limits limits) {
        List<String> errors = new ArrayList<>();
        checkName(payeeName, orDefaults(limits).payeeNameMaxLength(), errors);
        return errors;
    }

    /**
     * Checks only the merchant code ({@code null} or blank is valid: it is optional).
     *
     * @param merchantCode the code to check
     * @return the error messages; empty if valid
     */
    public static List<String> merchantCodeErrors(String merchantCode) {
        List<String> errors = new ArrayList<>();
        checkMerchantCode(merchantCode, errors);
        return errors;
    }

    /**
     * Checks only the transaction ID ({@code null} or blank is valid: it is optional).
     *
     * @param transactionId the value to check
     * @param limits the limits to apply
     * @return the error messages; empty if valid
     */
    public static List<String> transactionIdErrors(String transactionId, Limits limits) {
        List<String> errors = new ArrayList<>();
        checkReference("Transaction ID", transactionId, orDefaults(limits).transactionIdMaxLength(), errors);
        return errors;
    }

    /**
     * Checks only the reference URL ({@code null} or blank is valid: it is optional).
     *
     * @param referenceUrl the value to check
     * @param limits the limits to apply
     * @return the error messages; empty if valid
     */
    public static List<String> referenceUrlErrors(String referenceUrl, Limits limits) {
        List<String> errors = new ArrayList<>();
        checkUrl(referenceUrl, orDefaults(limits).referenceUrlMaxLength(), errors);
        return errors;
    }

    /**
     * Checks only the minimum amount ({@code null} is valid: it is optional).
     *
     * @param minimumAmount the value to check
     * @param limits the limits to apply
     * @return the error messages; empty if valid
     */
    public static List<String> minimumAmountErrors(BigDecimal minimumAmount, Limits limits) {
        List<String> errors = new ArrayList<>();
        checkAmount("Minimum amount", minimumAmount, orDefaults(limits).maxAmount(), errors);
        return errors;
    }

    /**
     * Checks only the UPI mode ({@code null} or blank is valid: it is optional).
     *
     * @param mode the value to check
     * @return the error messages; empty if valid
     */
    public static List<String> modeErrors(String mode) {
        List<String> errors = new ArrayList<>();
        checkMode(mode, errors);
        return errors;
    }

    /**
     * Checks only the UPI purpose code ({@code null} or blank is valid: it is optional).
     *
     * @param purpose the value to check
     * @return the error messages; empty if valid
     */
    public static List<String> purposeErrors(String purpose) {
        List<String> errors = new ArrayList<>();
        checkPurpose(purpose, errors);
        return errors;
    }

    /**
     * Checks only the organisation ID ({@code null} or blank is valid: it is optional).
     *
     * @param orgId the value to check
     * @return the error messages; empty if valid
     */
    public static List<String> orgIdErrors(String orgId) {
        List<String> errors = new ArrayList<>();
        checkOrgId(orgId, errors);
        return errors;
    }

    /**
     * Checks only the merchant ID ({@code null} or blank is valid: it is optional).
     *
     * @param merchantId the value to check
     * @param limits the limits to apply
     * @return the error messages; empty if valid
     */
    public static List<String> merchantIdErrors(String merchantId, Limits limits) {
        List<String> errors = new ArrayList<>();
        checkId("Merchant ID", merchantId, orDefaults(limits).merchantIdMaxLength(), errors);
        return errors;
    }

    /**
     * Checks only the store ID ({@code null} or blank is valid: it is optional).
     *
     * @param storeId the value to check
     * @param limits the limits to apply
     * @return the error messages; empty if valid
     */
    public static List<String> storeIdErrors(String storeId, Limits limits) {
        List<String> errors = new ArrayList<>();
        checkId("Store ID", storeId, orDefaults(limits).merchantIdMaxLength(), errors);
        return errors;
    }

    /**
     * Checks only the terminal ID ({@code null} or blank is valid: it is optional).
     *
     * @param terminalId the value to check
     * @param limits the limits to apply
     * @return the error messages; empty if valid
     */
    public static List<String> terminalIdErrors(String terminalId, Limits limits) {
        List<String> errors = new ArrayList<>();
        checkId("Terminal ID", terminalId, orDefaults(limits).merchantIdMaxLength(), errors);
        return errors;
    }

    /**
     * Checks only a payee's own ID (not a UPI ID).
     *
     * @param id the ID to check
     * @return the error messages; empty if valid
     */
    public static List<String> payeeIdErrors(String id) {
        if (isBlank(id)) {
            return List.of("Payee ID must not be blank");
        }
        if (!PAYEE_ID_PATTERN.matcher(id).matches()) {
            return List.of("Payee ID '" + id + "' must be 1 to 64 letters, digits, '.', '-' or '_'");
        }
        return List.of();
    }

    /**
     * Returns every problem with a payee, without throwing.
     *
     * @param payee  the payee to check
     * @param limits the limits to apply
     * @return the error messages; empty if the payee is valid
     */
    public static List<String> payeeErrors(Payee payee, Limits limits) {
        if (payee == null) {
            return List.of("Payee must not be null");
        }
        return payeeErrors(payee.id(), payee.vpa(), payee.name(), payee.merchantCode(), payee.mode(),
                payee.orgId(), payee.merchantId(), payee.storeId(), payee.terminalId(), limits);
    }

    static List<String> payeeErrors(String id, String vpa, String name, String merchantCode, String mode,
                                    String orgId, String merchantId, String storeId, String terminalId,
                                    Limits limits) {
        List<String> errors = new ArrayList<>(payeeIdErrors(id));
        errors.addAll(payeeVpaErrors(vpa));
        errors.addAll(payeeNameErrors(name, limits));
        errors.addAll(merchantCodeErrors(merchantCode));
        errors.addAll(modeErrors(mode));
        errors.addAll(orgIdErrors(orgId));
        errors.addAll(merchantIdErrors(merchantId, limits));
        errors.addAll(storeIdErrors(storeId, limits));
        errors.addAll(terminalIdErrors(terminalId, limits));
        return errors;
    }

    private static Limits orDefaults(Limits limits) {
        return limits != null ? limits : Limits.defaults();
    }

    static void throwIfAny(List<String> errors) {
        if (!errors.isEmpty()) {
            throw new QrIvoException(errors);
        }
    }

    static List<String> errors(String payeeVpa, String payeeName, BigDecimal amount, String note,
                               String transactionRef, String merchantCode, String transactionId,
                               String referenceUrl, BigDecimal minimumAmount, String mode,
                               String purpose, String orgId, String merchantId, String storeId,
                               String terminalId, Limits limits) {
        Limits effective = orDefaults(limits);
        List<String> errors = new ArrayList<>();
        checkVpa(payeeVpa, errors);
        checkName(payeeName, effective.payeeNameMaxLength(), errors);
        boolean amountOk = checkAmount("Amount", amount, effective.maxAmount(), errors);
        checkNote(note, effective.noteMaxLength(), errors);
        checkReference("Transaction ref", transactionRef, effective.transactionRefMaxLength(), errors);
        checkMerchantCode(merchantCode, errors);
        checkReference("Transaction ID", transactionId, effective.transactionIdMaxLength(), errors);
        checkUrl(referenceUrl, effective.referenceUrlMaxLength(), errors);
        boolean minimumOk = checkAmount("Minimum amount", minimumAmount, effective.maxAmount(), errors);
        if (amountOk && minimumOk && amount != null && minimumAmount != null
                && minimumAmount.compareTo(amount) > 0) {
            errors.add("Minimum amount " + display(minimumAmount)
                    + " must not be more than the amount " + display(amount));
        }
        checkMode(mode, errors);
        checkPurpose(purpose, errors);
        checkOrgId(orgId, errors);
        checkId("Merchant ID", merchantId, effective.merchantIdMaxLength(), errors);
        checkId("Store ID", storeId, effective.merchantIdMaxLength(), errors);
        checkId("Terminal ID", terminalId, effective.merchantIdMaxLength(), errors);
        checkRefPresent(transactionRef, mode, orgId, merchantId, storeId, terminalId, errors);
        return errors;
    }

    /** Merchant links need a reference, so the merchant can match the payment. */
    private static void checkRefPresent(String ref, String mode, String orgId, String merchantId,
                                        String storeId, String terminalId, List<String> errors) {
        if (!isBlank(ref)) {
            return;
        }
        List<String> needRef = new ArrayList<>();
        addIfSet("mode", mode, needRef);
        addIfSet("org ID", orgId, needRef);
        addIfSet("merchant ID", merchantId, needRef);
        addIfSet("store ID", storeId, needRef);
        addIfSet("terminal ID", terminalId, needRef);
        if (!needRef.isEmpty()) {
            errors.add("Transaction ref is required when these are set: " + String.join(", ", needRef));
        }
    }

    private static void addIfSet(String name, String value, List<String> names) {
        if (!isBlank(value)) {
            names.add(name);
        }
    }

    private static void checkVpa(String vpa, List<String> errors) {
        if (isBlank(vpa)) {
            errors.add("Payee UPI ID must not be blank");
        } else if (!VPA_PATTERN.matcher(vpa).matches()) {
            errors.add("Invalid UPI ID '" + vpa + "': expected format name@bank");
        }
    }

    private static void checkName(String name, int maxLength, List<String> errors) {
        if (isBlank(name)) {
            errors.add("Payee name must not be blank");
        } else if (length(name) > maxLength) {
            errors.add("Payee name is " + length(name) + " chars; max is " + maxLength);
        }
    }

    /** Returns whether the amount is fine; {@code label} starts each message. */
    private static boolean checkAmount(String label, BigDecimal amount, BigDecimal maxAmount,
                                       List<String> errors) {
        if (amount == null) {
            return true; // allowed: the customer types the amount in their UPI app
        }
        if (amount.signum() <= 0) {
            errors.add(label + " must be greater than 0, but was " + display(amount));
            return false;
        }
        boolean ok = true;
        int decimals = Math.max(0, amount.stripTrailingZeros().scale());
        if (decimals > MAX_AMOUNT_DECIMALS) {
            errors.add(label + " " + display(amount) + " has " + decimals
                    + " decimal places; max is " + MAX_AMOUNT_DECIMALS + " (paise)");
            ok = false;
        }
        // compareTo is cheap even for values like 1E+999999999 (it compares exponents first).
        if (amount.compareTo(ABSOLUTE_MAX_AMOUNT) > 0) {
            errors.add(label + " " + display(amount) + " is too large; max is "
                    + ABSOLUTE_MAX_AMOUNT.toPlainString());
            ok = false;
        } else if (maxAmount != null && amount.compareTo(maxAmount) > 0) {
            errors.add(label + " " + display(amount) + " is more than the maximum allowed "
                    + display(maxAmount));
            ok = false;
        }
        return ok;
    }

    /**
     * Plain digits for normal numbers; scientific notation for extreme ones, so that
     * {@code 1E+999999999} never expands into a billion-character string.
     */
    private static String display(BigDecimal value) {
        int scale = value.scale();
        return scale >= -20 && scale <= 20 ? value.toPlainString() : value.toString();
    }

    private static void checkNote(String note, int maxLength, List<String> errors) {
        if (!isBlank(note) && length(note) > maxLength) {
            errors.add("Note is " + length(note) + " chars; max is " + maxLength);
        }
    }

    private static void checkReference(String label, String ref, int maxLength, List<String> errors) {
        if (isBlank(ref)) {
            return;
        }
        checkLength(label, ref, maxLength, errors);
        if (!REF_PATTERN.matcher(ref).matches()) {
            errors.add(label + " '" + ref + "' may only contain letters, digits, '-' and '_'");
        }
    }

    private static void checkId(String label, String id, int maxLength, List<String> errors) {
        if (isBlank(id)) {
            return;
        }
        checkLength(label, id, maxLength, errors);
        if (!ALPHANUMERIC.matcher(id).matches()) {
            errors.add(label + " '" + id + "' may only contain letters and digits");
        }
    }

    private static void checkUrl(String url, int maxLength, List<String> errors) {
        if (isBlank(url)) {
            return;
        }
        checkLength("Reference URL", url, maxLength, errors);
        if (!isHttpsUrl(url)) {
            errors.add("Invalid reference URL '" + url
                    + "': expected a full https:// URL, e.g. https://shop.example/orders/123");
        }
    }

    private static boolean isHttpsUrl(String url) {
        try {
            URI uri = new URI(url);
            return "https".equalsIgnoreCase(uri.getScheme()) && !isBlank(uri.getRawAuthority());
        } catch (URISyntaxException e) {
            return false;
        }
    }

    private static void checkLength(String label, String value, int maxLength, List<String> errors) {
        if (length(value) > maxLength) {
            errors.add(label + " is " + length(value) + " chars; max is " + maxLength);
        }
    }

    private static void checkMode(String mode, List<String> errors) {
        if (!isBlank(mode) && !TWO_DIGITS.matcher(mode).matches()) {
            errors.add("Mode '" + mode + "' must be exactly 2 digits, e.g. 01");
        }
    }

    private static void checkPurpose(String purpose, List<String> errors) {
        if (!isBlank(purpose) && !TWO_DIGITS.matcher(purpose).matches()) {
            errors.add("Purpose '" + purpose + "' must be exactly 2 digits, e.g. 00");
        }
    }

    private static void checkOrgId(String orgId, List<String> errors) {
        if (!isBlank(orgId) && !SIX_DIGITS.matcher(orgId).matches()) {
            errors.add("Org ID '" + orgId + "' must be exactly 6 digits, e.g. 123456");
        }
    }

    private static void checkMerchantCode(String code, List<String> errors) {
        if (!isBlank(code) && !MERCHANT_CODE_PATTERN.matcher(code).matches()) {
            errors.add("Merchant code '" + code + "' must be exactly 4 digits, e.g. 5411");
        }
    }

    static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    /** Length in user-visible characters (code points), so Tamil/Hindi/emoji count correctly. */
    private static int length(String s) {
        return s.codePointCount(0, s.length());
    }
}
