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
 */
public record UpiPayment(
        String payeeVpa,
        String payeeName,
        BigDecimal amount,
        String note,
        String transactionRef,
        String merchantCode) {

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
        UpiValidator.throwIfAny(UpiValidator.errors(payeeVpa, payeeName, amount, note,
                transactionRef, merchantCode, UpiValidator.Limits.structuralOnly()));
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
                    transactionRef, merchantCode, limits));
            return new UpiPayment(payeeVpa, payeeName, amount, note, transactionRef, merchantCode);
        }
    }
}
