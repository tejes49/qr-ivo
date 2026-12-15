package io.github.tejes49.qrivo.payments;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * What {@link StatementReconciler} found for one credit line of a bank statement.
 *
 * <p>The narration can contain a customer's name and UPI ID, so show it only to admins and don't log it.
 *
 * @param result     the outcome
 * @param lineNumber where the line starts in the file, counted from 1
 * @param date       the date on the statement
 * @param narration  the bank's text for this line
 * @param amount     the amount that came in, in rupees
 * @param externalId ID made from the line's content. It is the same if the line is uploaded again
 * @param payment    the payment request as it was stored at that moment, or {@code null} for
 *                   {@link Result#AMBIGUOUS} and {@link Result#UNMATCHED}
 */
public record ReconciledLine(Result result, int lineNumber, LocalDate date, String narration,
                             BigDecimal amount, String externalId, PaymentRequest payment) {

    /**
     * The outcome for one line. {@link StatementReconciler#reconcile} only reports it;
     * {@link StatementReconciler#apply} stores what is described here.
     */
    public enum Result {

        /**
         * One known reference, the exact amount, in time. Becomes {@code PAID} if the reconciler
         * confirms automatically; otherwise an admin decides with {@link StatementReconciler#confirm}.
         */
        MATCHED,

        /** A known reference, but the request had already expired. Needs review. */
        LATE,

        /** A known reference with another amount. Needs review. */
        AMOUNT_MISMATCH,

        /**
         * The request already has another payment, or an earlier line of this file pays it, so the
         * customer may have paid twice. Added to the request's reviews. Nothing is stored while that
         * earlier line is an unconfirmed {@link #MATCHED}: confirm it, then apply this line again.
         */
        DUPLICATE,

        /** The request was cancelled, so the money probably has to go back. Added to its reviews. */
        PAID_AFTER_CANCEL,

        /** This very line was recorded before, e.g. from an overlapping statement. Nothing to do. */
        ALREADY_RECORDED,

        /** Several known references in one line. Nothing is stored; a person must look at it. */
        AMBIGUOUS,

        /** No known reference: other income, or the bank cut or split the note. Nothing is stored. */
        UNMATCHED
    }
}
