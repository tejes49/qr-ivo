package io.github.tejes49.qrivo.core;

import java.math.BigDecimal;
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
 * names or notes on screen. The note limit can be changed with
 * {@link Limits#withNoteMaxLength(int)} or {@code qr-ivo.note-max-length}.
 */
public final class UpiValidator {

    /** Allowed UPI ID (VPA) format: {@code name@bank}. */
    public static final Pattern VPA_PATTERN =
            Pattern.compile("^[a-zA-Z0-9._-]{2,256}@[a-zA-Z0-9]{2,64}$");

    /** Maximum payee name length, in characters. A conservative default, not an NPCI value. */
    public static final int MAX_NAME_LENGTH = 99;

    /**
     * Default maximum note length, in characters. A conservative default, not an NPCI value;
     * change it with {@link Limits#withNoteMaxLength(int)} or {@code qr-ivo.note-max-length}.
     */
    public static final int DEFAULT_NOTE_MAX_LENGTH = 50;

    /** Maximum transaction reference length, in characters. A conservative default, not an NPCI value. */
    public static final int MAX_REF_LENGTH = 35;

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

    private UpiValidator() {
    }

    /**
     * Configurable limits used during validation.
     *
     * @param maxAmount     the largest allowed amount, or {@code null} for no upper limit
     * @param noteMaxLength the longest allowed note, in characters; must be at least 1
     */
    public record Limits(BigDecimal maxAmount, int noteMaxLength) {

        /**
         * Checks the limits themselves.
         *
         * @throws QrIvoException if {@code maxAmount} is not positive or {@code noteMaxLength} is below 1
         */
        public Limits {
            List<String> errors = new ArrayList<>();
            if (maxAmount != null && maxAmount.signum() <= 0) {
                errors.add("Max amount must be greater than 0, but was " + display(maxAmount));
            }
            if (noteMaxLength < 1) {
                errors.add("Note max length must be at least 1, but was " + noteMaxLength);
            }
            if (!errors.isEmpty()) {
                throw new QrIvoException(errors);
            }
        }

        /**
         * Returns the default limits: no maximum amount, notes up to
         * {@value UpiValidator#DEFAULT_NOTE_MAX_LENGTH} characters.
         *
         * @return the default limits
         */
        public static Limits defaults() {
            return new Limits(null, DEFAULT_NOTE_MAX_LENGTH);
        }

        /**
         * Returns a copy of these limits with a different maximum amount.
         *
         * @param maxAmount the largest allowed amount, or {@code null} for no upper limit
         * @return new limits
         */
        public Limits withMaxAmount(BigDecimal maxAmount) {
            return new Limits(maxAmount, noteMaxLength);
        }

        /**
         * Returns a copy of these limits with a different maximum note length.
         *
         * @param noteMaxLength the longest allowed note, in characters
         * @return new limits
         */
        public Limits withNoteMaxLength(int noteMaxLength) {
            return new Limits(maxAmount, noteMaxLength);
        }

        /** Limits that never reject anything on their own: no max amount, no note length cap. */
        static Limits structuralOnly() {
            return new Limits(null, Integer.MAX_VALUE);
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
                payment.transactionRef(), payment.merchantCode(), limits);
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
     * Checks only the payee name. Useful for validating configuration field by field.
     *
     * @param payeeName the name to check
     * @return the error messages; empty if valid
     */
    public static List<String> payeeNameErrors(String payeeName) {
        List<String> errors = new ArrayList<>();
        checkName(payeeName, errors);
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

    static void throwIfAny(List<String> errors) {
        if (!errors.isEmpty()) {
            throw new QrIvoException(errors);
        }
    }

    static List<String> errors(String payeeVpa, String payeeName, BigDecimal amount, String note,
                               String transactionRef, String merchantCode, Limits limits) {
        Limits effective = limits != null ? limits : Limits.defaults();
        List<String> errors = new ArrayList<>();
        checkVpa(payeeVpa, errors);
        checkName(payeeName, errors);
        checkAmount(amount, effective.maxAmount(), errors);
        checkNote(note, effective.noteMaxLength(), errors);
        checkRef(transactionRef, errors);
        checkMerchantCode(merchantCode, errors);
        return errors;
    }

    private static void checkVpa(String vpa, List<String> errors) {
        if (isBlank(vpa)) {
            errors.add("Payee UPI ID must not be blank");
        } else if (!VPA_PATTERN.matcher(vpa).matches()) {
            errors.add("Invalid UPI ID '" + vpa + "': expected format name@bank");
        }
    }

    private static void checkName(String name, List<String> errors) {
        if (isBlank(name)) {
            errors.add("Payee name must not be blank");
        } else if (length(name) > MAX_NAME_LENGTH) {
            errors.add("Payee name is " + length(name) + " chars; max is " + MAX_NAME_LENGTH);
        }
    }

    private static void checkAmount(BigDecimal amount, BigDecimal maxAmount, List<String> errors) {
        if (amount == null) {
            return; // allowed: the customer types the amount in their UPI app
        }
        if (amount.signum() <= 0) {
            errors.add("Amount must be greater than 0, but was " + display(amount));
            return;
        }
        int decimals = Math.max(0, amount.stripTrailingZeros().scale());
        if (decimals > MAX_AMOUNT_DECIMALS) {
            errors.add("Amount " + display(amount) + " has " + decimals
                    + " decimal places; max is " + MAX_AMOUNT_DECIMALS + " (paise)");
        }
        // compareTo is cheap even for values like 1E+999999999 (it compares exponents first).
        if (amount.compareTo(ABSOLUTE_MAX_AMOUNT) > 0) {
            errors.add("Amount " + display(amount) + " is too large; max is "
                    + ABSOLUTE_MAX_AMOUNT.toPlainString());
        } else if (maxAmount != null && amount.compareTo(maxAmount) > 0) {
            errors.add("Amount " + display(amount) + " is more than the maximum allowed "
                    + display(maxAmount));
        }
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

    private static void checkRef(String ref, List<String> errors) {
        if (isBlank(ref)) {
            return;
        }
        if (length(ref) > MAX_REF_LENGTH) {
            errors.add("Transaction ref is " + length(ref) + " chars; max is " + MAX_REF_LENGTH);
        }
        if (!REF_PATTERN.matcher(ref).matches()) {
            errors.add("Transaction ref '" + ref + "' may only contain letters, digits, '-' and '_'");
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
