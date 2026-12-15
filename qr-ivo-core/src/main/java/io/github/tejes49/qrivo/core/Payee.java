package io.github.tejes49.qrivo.core;

/**
 * Someone who can be paid: a UPI ID, a name, and optional merchant details. Immutable.
 *
 * <p>Create one with {@link #builder(String)}. Formats are checked with the same rules as
 * {@link UpiPayment}; blank optional fields are stored as {@code null}. Configurable length limits
 * are not checked here, see {@link UpiValidator#payeeErrors(Payee, UpiValidator.Limits)}.
 *
 * <p>If {@code mode}, {@code orgId}, {@code merchantId}, {@code storeId} or {@code terminalId} is set,
 * every payment to this payee needs a transaction ref.
 *
 * @param id           your own ID for this payee, e.g. {@code painter-ravi} (required). Not a UPI ID,
 *                     and not secret: it may appear in URLs
 * @param vpa          UPI ID that receives the money, e.g. {@code shop@okaxis} (required)
 * @param name         name shown to the payer (required)
 * @param merchantCode 4-digit merchant category code, or {@code null}
 * @param mode         2-digit UPI mode, or {@code null}
 * @param orgId        6-digit organisation ID, or {@code null}
 * @param merchantId   merchant ID, or {@code null}
 * @param storeId      store ID, or {@code null}
 * @param terminalId   terminal ID, or {@code null}
 */
public record Payee(
        String id,
        String vpa,
        String name,
        String merchantCode,
        String mode,
        String orgId,
        String merchantId,
        String storeId,
        String terminalId) {

    /**
     * Normalizes blank optional fields to {@code null} and checks every format.
     *
     * @throws QrIvoException listing every problem found
     */
    public Payee {
        merchantCode = blankToNull(merchantCode);
        mode = blankToNull(mode);
        orgId = blankToNull(orgId);
        merchantId = blankToNull(merchantId);
        storeId = blankToNull(storeId);
        terminalId = blankToNull(terminalId);
        UpiValidator.throwIfAny(UpiValidator.payeeErrors(id, vpa, name, merchantCode, mode, orgId,
                merchantId, storeId, terminalId, UpiValidator.Limits.structuralOnly()));
    }

    private static String blankToNull(String s) {
        return UpiValidator.isBlank(s) ? null : s;
    }

    /**
     * Starts building a payee.
     *
     * @param id your own ID for this payee: letters, digits, {@code .}, {@code -} and {@code _}
     * @return a new builder
     */
    public static Builder builder(String id) {
        return new Builder(id);
    }

    /** Builder for {@link Payee}. Not thread-safe. */
    public static final class Builder {

        private final String id;
        private String vpa;
        private String name;
        private String merchantCode;
        private String mode;
        private String orgId;
        private String merchantId;
        private String storeId;
        private String terminalId;

        private Builder(String id) {
            this.id = id;
        }

        /**
         * Sets the UPI ID that receives the money (required).
         *
         * @param vpa e.g. {@code shop@okaxis}
         * @return this builder
         */
        public Builder vpa(String vpa) {
            this.vpa = vpa;
            return this;
        }

        /**
         * Sets the name shown to the payer (required).
         *
         * @param name the name
         * @return this builder
         */
        public Builder name(String name) {
            this.name = name;
            return this;
        }

        /**
         * Sets the merchant category code.
         *
         * @param merchantCode 4 digits
         * @return this builder
         */
        public Builder merchantCode(String merchantCode) {
            this.merchantCode = merchantCode;
            return this;
        }

        /**
         * Sets the UPI mode. Required if links are signed.
         *
         * @param mode 2 digits, e.g. {@code 05}
         * @return this builder
         */
        public Builder mode(String mode) {
            this.mode = mode;
            return this;
        }

        /**
         * Sets the organisation ID. Required if links are signed.
         *
         * @param orgId 6 digits
         * @return this builder
         */
        public Builder orgId(String orgId) {
            this.orgId = orgId;
            return this;
        }

        /**
         * Sets the merchant ID.
         *
         * @param merchantId letters and digits only
         * @return this builder
         */
        public Builder merchantId(String merchantId) {
            this.merchantId = merchantId;
            return this;
        }

        /**
         * Sets the store ID.
         *
         * @param storeId letters and digits only
         * @return this builder
         */
        public Builder storeId(String storeId) {
            this.storeId = storeId;
            return this;
        }

        /**
         * Sets the terminal ID.
         *
         * @param terminalId letters and digits only
         * @return this builder
         */
        public Builder terminalId(String terminalId) {
            this.terminalId = terminalId;
            return this;
        }

        /**
         * Validates every field and creates the payee.
         *
         * @return the payee
         * @throws QrIvoException listing every problem found
         */
        public Payee build() {
            return new Payee(id, vpa, name, merchantCode, mode, orgId, merchantId, storeId, terminalId);
        }
    }
}
