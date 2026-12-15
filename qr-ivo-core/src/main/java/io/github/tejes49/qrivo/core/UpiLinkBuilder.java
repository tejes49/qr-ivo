package io.github.tejes49.qrivo.core;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * Builds a {@code upi://pay?...} link from a {@link UpiPayment}.
 *
 * <p>Parameters always appear in the same order: {@code pa, pn, mc, tid, tr, tn, am, mam,
 * cu, url, mode, purpose, orgid, mid, msid, mtid}. Empty ones are skipped, and
 * {@code cu=INR} is always added. Values are UTF-8 percent-encoded with {@code %20} for
 * spaces (UPI apps don't accept {@code +}), and the {@code @} in the UPI ID is kept readable.
 *
 * <pre>{@code
 * upi://pay?pa=shop@okaxis&pn=Tejes%20Store&tr=ORD123&tn=Order%20123&am=499.00&cu=INR
 * }</pre>
 */
public final class UpiLinkBuilder {

    /** Every link starts with this. */
    public static final String PREFIX = "upi://pay?";

    /** The only currency UPI supports. */
    public static final String CURRENCY = "INR";

    private UpiLinkBuilder() {
    }

    /**
     * Builds the UPI payment link.
     *
     * @param payment a payment created with {@link UpiPayment#builder()}
     * @return the link, e.g. {@code upi://pay?pa=shop@okaxis&pn=Shop&am=499.00&cu=INR}
     * @throws QrIvoException if {@code payment} is {@code null}
     */
    public static String build(UpiPayment payment) {
        if (payment == null) {
            throw new QrIvoException("Payment must not be null");
        }
        StringBuilder link = new StringBuilder(PREFIX);
        link.append("pa=").append(encodeVpa(payment.payeeVpa()));
        append(link, "pn", payment.payeeName());
        append(link, "mc", payment.merchantCode());
        append(link, "tid", payment.transactionId());
        append(link, "tr", payment.transactionRef());
        append(link, "tn", payment.note());
        if (payment.amount() != null) {
            append(link, "am", formatAmount(payment.amount()));
        }
        if (payment.minimumAmount() != null) {
            append(link, "mam", formatAmount(payment.minimumAmount()));
        }
        append(link, "cu", CURRENCY);
        append(link, "url", payment.referenceUrl());
        append(link, "mode", payment.mode());
        append(link, "purpose", payment.purpose());
        append(link, "orgid", payment.orgId());
        append(link, "mid", payment.merchantId());
        append(link, "msid", payment.storeId());
        append(link, "mtid", payment.terminalId());
        return link.toString();
    }

    private static void append(StringBuilder link, String key, String value) {
        if (value != null && !value.isBlank()) {
            link.append('&').append(key).append('=').append(encode(value));
        }
    }

    /** Always 2 decimals, never scientific notation: 499 → 499.00, 1E+3 → 1000.00. */
    private static String formatAmount(BigDecimal amount) {
        // UpiPayment guarantees at most 2 significant decimals, so no rounding ever happens.
        return amount.setScale(2, RoundingMode.UNNECESSARY).toPlainString();
    }

    private static String encodeVpa(String vpa) {
        return encode(vpa).replace("%40", "@");
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
