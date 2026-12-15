package io.github.tejes49.qrivo.core;

import java.math.BigDecimal;

/**
 * The data for one UPI payment request. Immutable.
 *
 * <p>Create one with {@link #builder()}; {@link Builder#build()} validates every
 * field and throws a {@link QrIvoException} listing all problems at once.
 *
 * <p>Optional text fields that are blank are stored as {@code null}.
 *
 * @param payeeVpa       payee UPI ID, e.g. {@code shop@okaxis} (required)
 * @param payeeName      payee name shown to the payer (required)
 * @param amount         amount in rupees, or {@code null} to let the payer type it
 * @param note           transaction note shown to the payer, or {@code null}
 * @param transactionRef your reference, e.g. an order ID, or {@code null}
 * @param merchantCode   4-digit merchant category code, or {@code null}
 * @param transactionId  transaction ID ({@code tid}), usually issued by your PSP, or {@code null}
 * @param referenceUrl   {@code https://} page about this payment, e.g. the invoice, or {@code null}
 * @param minimumAmount  smallest amount in rupees the payer may pay, or {@code null}
 * @param mode           2-digit UPI mode, e.g. {@code 01} static QR or {@code 04} intent, or {@code null}
 * @param purpose        2-digit UPI purpose code, or {@code null}
 * @param orgId          6-digit organisation ID, or {@code null}
 * @param merchantId     merchant ID, or {@code null}
 * @param storeId        store ID, or {@code null}
 * @param terminalId     terminal ID, or {@code null}
 */
public record UpiPayment(
        String payeeVpa,
        String payeeName,
        BigDecimal amount,
        String note,
        String transactionRef,
        String merchantCode,
        String transactionId,
        String referenceUrl,
        BigDecimal minimumAmount,
        String mode,
        String purpose,
        String orgId,
        String merchantId,
        String storeId,
        String terminalId) {

    /**
     * Normalizes blank optional fields to {@code null} and checks the rules that do not
     * depend on configurable limits, so an invalid {@code UpiPayment} can never exist
     * even when this constructor is called directly.
     *
     * @throws QrIvoException listing every problem found
     */
    public UpiPayment {
        note = blankToNull(note);
        transactionRef = blankToNull(transactionRef);
        merchantCode = blankToNull(merchantCode);
        transactionId = blankToNull(transactionId);
        referenceUrl = blankToNull(referenceUrl);
        mode = blankToNull(mode);
        purpose = blankToNull(purpose);
        orgId = blankToNull(orgId);
        merchantId = blankToNull(merchantId);
        storeId = blankToNull(storeId);
        terminalId = blankToNull(terminalId);
        UpiValidator.throwIfAny(UpiValidator.errors(payeeVpa, payeeName, amount, note,
                transactionRef, merchantCode, transactionId, referenceUrl, minimumAmount, mode,
                purpose, orgId, merchantId, storeId, terminalId,
                UpiValidator.Limits.structuralOnly()));
    }

    /**
     * Creates a payment with only the fields that existed in 0.1.0. As in 0.1.0, the name and
     * transaction ref are held to the default maximum lengths and the note is not.
     *
     * @param payeeVpa       payee UPI ID (required)
     * @param payeeName      payee name shown to the payer (required)
     * @param amount         amount in rupees, or {@code null}
     * @param note           transaction note, or {@code null}
     * @param transactionRef your reference, or {@code null}
     * @param merchantCode   4-digit merchant category code, or {@code null}
     * @throws QrIvoException listing the problems found
     */
    public UpiPayment(String payeeVpa, String payeeName, BigDecimal amount, String note,
                      String transactionRef, String merchantCode) {
        this(payeeVpa, payeeName, amount, note, transactionRef, merchantCode,
                null, null, null, null, null, null, null, null, null);
        UpiValidator.validate(this,
                UpiValidator.Limits.defaults().withNoteMaxLength(Integer.MAX_VALUE));
    }

    /**
     * Starts building a payment.
     *
     * @return a new, empty builder
     */
    public static Builder builder() {
        return new Builder();
    }

    private static String blankToNull(String s) {
        return UpiValidator.isBlank(s) ? null : s;
    }

    /** Builder for {@link UpiPayment}. Not thread-safe; use one per payment. */
    public static final class Builder {

        private String payeeVpa;
        private String payeeName;
        private BigDecimal amount;
        private String note;
        private String transactionRef;
        private String merchantCode;
        private String transactionId;
        private String referenceUrl;
        private BigDecimal minimumAmount;
        private String mode;
        private String purpose;
        private String orgId;
        private String merchantId;
        private String storeId;
        private String terminalId;
        private UpiValidator.Limits limits = UpiValidator.Limits.defaults();

        private Builder() {
        }

        /**
         * Sets the payee UPI ID (required).
         *
         * @param payeeVpa e.g. {@code shop@okaxis}
         * @return this builder
         */
        public Builder payeeVpa(String payeeVpa) {
            this.payeeVpa = payeeVpa;
            return this;
        }

        /**
         * Sets the payee name (required).
         *
         * @param payeeName the name the payer sees
         * @return this builder
         */
        public Builder payeeName(String payeeName) {
            this.payeeName = payeeName;
            return this;
        }

        /**
         * Sets the amount in rupees. Leave unset or {@code null} to let the payer type it.
         *
         * @param amount a positive amount with at most 2 decimal places
         * @return this builder
         */
        public Builder amount(BigDecimal amount) {
            this.amount = amount;
            return this;
        }

        /**
         * Sets the note shown to the payer.
         *
         * @param note the note, or {@code null}
         * @return this builder
         */
        public Builder note(String note) {
            this.note = note;
            return this;
        }

        /**
         * Sets your transaction reference, such as an order ID.
         *
         * @param transactionRef letters, digits, {@code -} and {@code _} only
         * @return this builder
         */
        public Builder transactionRef(String transactionRef) {
            this.transactionRef = transactionRef;
            return this;
        }

        /**
         * Sets the 4-digit merchant category code (merchant accounts only).
         *
         * @param merchantCode e.g. {@code 5411}
         * @return this builder
         */
        public Builder merchantCode(String merchantCode) {
            this.merchantCode = merchantCode;
            return this;
        }

        /**
         * Sets the transaction ID ({@code tid}), usually issued by your PSP.
         *
         * @param transactionId letters, digits, {@code -} and {@code _} only
         * @return this builder
         */
        public Builder transactionId(String transactionId) {
            this.transactionId = transactionId;
            return this;
        }

        /**
         * Sets a page about this payment, such as the invoice ({@code url}).
         *
         * @param referenceUrl an {@code https://} URL
         * @return this builder
         */
        public Builder referenceUrl(String referenceUrl) {
            this.referenceUrl = referenceUrl;
            return this;
        }

        /**
         * Sets the smallest amount the payer may pay ({@code mam}).
         *
         * @param minimumAmount a positive amount, not more than {@link #amount(BigDecimal)} when both are set
         * @return this builder
         */
        public Builder minimumAmount(BigDecimal minimumAmount) {
            this.minimumAmount = minimumAmount;
            return this;
        }

        /**
         * Sets the UPI mode. Needs a {@link #transactionRef(String) transaction ref}.
         *
         * @param mode 2 digits, e.g. {@code 01} static QR, {@code 02} secure QR, {@code 04} intent,
         *             {@code 05} secure intent
         * @return this builder
         */
        public Builder mode(String mode) {
            this.mode = mode;
            return this;
        }

        /**
         * Sets the UPI purpose code.
         *
         * @param purpose 2 digits
         * @return this builder
         */
        public Builder purpose(String purpose) {
            this.purpose = purpose;
            return this;
        }

        /**
         * Sets the organisation ID. Needs a {@link #transactionRef(String) transaction ref}.
         *
         * @param orgId 6 digits
         * @return this builder
         */
        public Builder orgId(String orgId) {
            this.orgId = orgId;
            return this;
        }

        /**
         * Sets the merchant ID ({@code mid}). Needs a {@link #transactionRef(String) transaction ref}.
         *
         * @param merchantId letters and digits only
         * @return this builder
         */
        public Builder merchantId(String merchantId) {
            this.merchantId = merchantId;
            return this;
        }

        /**
         * Sets the store ID ({@code msid}). Needs a {@link #transactionRef(String) transaction ref}.
         *
         * @param storeId letters and digits only
         * @return this builder
         */
        public Builder storeId(String storeId) {
            this.storeId = storeId;
            return this;
        }

        /**
         * Sets the terminal ID ({@code mtid}). Needs a {@link #transactionRef(String) transaction ref}.
         *
         * @param terminalId letters and digits only
         * @return this builder
         */
        public Builder terminalId(String terminalId) {
            this.terminalId = terminalId;
            return this;
        }

        /**
         * Sets the limits used when {@link #build()} validates. Defaults to
         * {@link UpiValidator.Limits#defaults()}.
         *
         * @param limits the limits to apply
         * @return this builder
         */
        public Builder limits(UpiValidator.Limits limits) {
            this.limits = limits != null ? limits : UpiValidator.Limits.defaults();
            return this;
        }

        /**
         * Validates every field and creates the payment.
         *
         * @return the validated payment
         * @throws QrIvoException listing every problem found
         */
        public UpiPayment build() {
            UpiValidator.throwIfAny(UpiValidator.errors(payeeVpa, payeeName, amount, note,
                    transactionRef, merchantCode, transactionId, referenceUrl, minimumAmount, mode,
                    purpose, orgId, merchantId, storeId, terminalId, limits));
            return new UpiPayment(payeeVpa, payeeName, amount, note, transactionRef, merchantCode,
                    transactionId, referenceUrl, minimumAmount, mode, purpose, orgId, merchantId,
                    storeId, terminalId);
        }
    }
}
