package io.github.tejes49.qrivo.razorpay;

import java.math.BigDecimal;

/**
 * A payment as Razorpay reports it.
 *
 * @param id       Razorpay's payment ID, e.g. {@code pay_HO2fEpc9JeOQU5}
 * @param amount   amount in rupees
 * @param currency e.g. {@code INR}
 * @param status   {@code created}, {@code authorized}, {@code captured}, {@code refunded} or
 *                 {@code failed}
 */
public record RazorpayPayment(String id, BigDecimal amount, String currency, String status) {

    /**
     * Tells whether the money arrived and was not given back.
     *
     * @return {@code true} for a captured payment in rupees
     */
    public boolean isReceived() {
        return "captured".equals(status) && "INR".equals(currency);
    }
}
