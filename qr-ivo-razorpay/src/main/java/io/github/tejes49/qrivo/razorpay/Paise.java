package io.github.tejes49.qrivo.razorpay;

import java.math.BigDecimal;

/** Exact conversion between rupees and paise. Razorpay sends and expects whole paise. */
final class Paise {

    private Paise() {
    }

    /**
     * ₹499.00 → 49900. A {@code long}, because qr-ivo's largest amount doesn't fit an {@code int}.
     *
     * @throws ArithmeticException if there is a fraction of a paisa
     */
    static long fromRupees(BigDecimal rupees) {
        return rupees.movePointRight(2).longValueExact();
    }

    /** 49900 → ₹499.00, always with 2 decimal places. */
    static BigDecimal toRupees(long paise) {
        return BigDecimal.valueOf(paise, 2);
    }
}
