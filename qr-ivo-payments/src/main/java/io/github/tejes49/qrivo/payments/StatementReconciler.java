package io.github.tejes49.qrivo.payments;

import io.github.tejes49.qrivo.core.QrIvoException;
import io.github.tejes49.qrivo.core.UpiValidator;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds payments in a bank statement, for shops that get money straight to their UPI ID without a
 * gateway. Thread-safe.
 *
 * <p>It looks for the reference of a payment request in the narration of every credit line and
 * compares the amount. It never guesses: a reference that the bank cut or split over two lines is
 * {@link ReconciledLine.Result#UNMATCHED}.
 *
 * <p>It works in two steps:
 * <ol>
 *   <li>{@link #reconcile} reads the file and returns a report. It changes nothing, so a wrong
 *       {@link StatementMapping} does no harm.</li>
 *   <li>{@link #apply(ReconciliationReport)} stores the outcome. Late payments, wrong amounts and
 *       double payments go to review, never to {@code PAID}. Matches become {@code PAID} only with
 *       {@code autoConfirm}; otherwise an admin accepts each one with {@link #confirm}.</li>
 * </ol>
 *
 * <p><b>Anyone who can upload a statement can make orders count as paid.</b> Call this only behind your
 * own admin login, with a file downloaded from the bank.
 *
 * <p>A payment found after its request expired is {@link ReconciledLine.Result#LATE}, even if the
 * customer paid in time, because a statement rarely shows the time. If you reconcile once a day, set
 * {@link PaymentService.Builder#expiry} to a few days.
 */
public final class StatementReconciler {

    private static final int MAX_FILE_BYTES = 20 * 1024 * 1024;

    private static final Pattern WORD = Pattern.compile("[A-Za-z0-9]+");

    /** Digits with or without Indian or Western grouping. The last group has 3 digits, so 499,00 is refused. */
    private static final Pattern AMOUNT =
            Pattern.compile("([+-]?)(\\d{1,20}|\\d{1,3}(?:,\\d{2,3}){0,8},\\d{3})(\\.\\d{1,10})?");
    private static final Pattern CURRENCY = Pattern.compile("^(?:₹|INR|Rs\\.?)\\s*", Pattern.CASE_INSENSITIVE);
    private static final Pattern DIRECTION = Pattern.compile("\\s*\\(?(Cr|Dr)\\.?\\)?$", Pattern.CASE_INSENSITIVE);

    private final PaymentService payments;
    private final boolean autoConfirm;

    /**
     * Creates a reconciler that leaves every match to an admin.
     *
     * @param payments the service that made the payment requests
     */
    public StatementReconciler(PaymentService payments) {
        this(payments, false);
    }

    /**
     * Creates a reconciler.
     *
     * @param payments    the service that made the payment requests
     * @param autoConfirm {@code true} if {@link #apply(ReconciliationReport)} may mark
     *                    {@link ReconciledLine.Result#MATCHED} payments as paid without asking an admin
     */
    public StatementReconciler(PaymentService payments, boolean autoConfirm) {
        this.payments = Objects.requireNonNull(payments, "payments");
        this.autoConfirm = autoConfirm;
    }

    /**
     * Reads a statement and checks every credit line. <b>Changes nothing</b>, whatever it finds. Lines
     * that were applied before, e.g. from an overlapping statement, are
     * {@link ReconciledLine.Result#ALREADY_RECORDED}.
     *
     * @param statement the CSV file, up to 20 MB; not closed
     * @param mapping   how to read it
     * @return what was found; give it to {@link #apply(ReconciliationReport)} to store it
     * @throws IOException    if reading the stream fails
     * @throws QrIvoException if the file is too large or is not valid CSV
     */
    public ReconciliationReport reconcile(InputStream statement, StatementMapping mapping) throws IOException {
        byte[] bytes = statement.readNBytes(MAX_FILE_BYTES + 1);
        if (bytes.length > MAX_FILE_BYTES) {
            throw new QrIvoException("The statement is too large; max is 20 MB");
        }
        List<StatementCsv.Row> rows =
                StatementCsv.parse(new String(bytes, mapping.charset()), mapping.delimiter());

        List<Credit> credits = new ArrayList<>();
        List<ReconciliationReport.Problem> problems = new ArrayList<>();
        Map<String, Integer> sameLines = new HashMap<>();
        int skipped = 0;
        for (StatementCsv.Row row : rows.subList(Math.min(mapping.skipRows(), rows.size()), rows.size())) {
            if (row.isBlank()) {
                continue;
            }
            try {
                Optional<Credit> credit = read(row, mapping, sameLines);
                if (credit.isPresent()) {
                    credits.add(credit.get());
                } else {
                    skipped++;
                }
            } catch (QrIvoException e) {
                problems.add(new ReconciliationReport.Problem(row.lineNumber(), e.getMessage()));
            }
        }

        List<ReconciledLine> lines = new ArrayList<>();
        Set<String> seen = new HashSet<>();      // payments that an earlier line of this file pays
        for (Credit credit : credits) {
            lines.add(check(credit, seen));
        }
        return new ReconciliationReport(lines, problems, skipped);
    }

    /**
     * Stores the outcome of a whole report. Same as {@link #apply(List)} with all its lines.
     *
     * @param report a report from {@link #reconcile}
     * @return the lines with their outcome and payment as they are now
     */
    public List<ReconciledLine> apply(ReconciliationReport report) {
        return apply(report.lines());
    }

    /**
     * Stores the outcome of some lines, in the given order:
     * <ul>
     *   <li>{@code MATCHED}: {@code PAID} with {@code autoConfirm}; otherwise unchanged, use
     *       {@link #confirm}.</li>
     *   <li>{@code LATE}, {@code AMOUNT_MISMATCH}, {@code DUPLICATE} and {@code PAID_AFTER_CANCEL}: added
     *       to the request's reviews.</li>
     *   <li>{@code AMBIGUOUS}, {@code UNMATCHED} and {@code ALREADY_RECORDED}: nothing.</li>
     * </ul>
     *
     * <p>Every line is checked again first, because the payment may have changed since the report. For
     * example, a match whose request expired meanwhile is now {@code LATE} and goes to review.
     *
     * <p>Applying the same lines again is safe, also at the same time: each line is recorded once. If
     * the {@link PaymentStore} fails halfway, the lines before that stay recorded; just apply again.
     *
     * @param lines lines from {@link #reconcile}. Keep them on the server; don't accept their values
     *              from a browser
     * @return the same lines with their outcome and payment as they are now
     */
    public List<ReconciledLine> apply(List<ReconciledLine> lines) {
        return lines.stream().map(this::apply).toList();
    }

    private ReconciledLine apply(ReconciledLine line) {
        if (line.payment() == null) {
            return line;
        }
        String reference = line.payment().reference();
        PaymentRequest payment = payments.findByReference(reference)
                .orElseThrow(() -> new QrIvoException("Unknown payment reference"));
        if (payment.hasPayment(line.externalId())) {
            return update(line, ReconciledLine.Result.ALREADY_RECORDED, payment);
        }
        // No problem means that recording it now would mark the request as paid. Only a match may do
        // that: a second payment must not slip through while the first one waits for an admin. This
        // can't change before markPaid, because a problem never goes away again.
        boolean mayPay = autoConfirm && line.result() == ReconciledLine.Result.MATCHED;
        if (payments.problemWith(payment, line.amount()) == null && !mayPay) {
            return update(line, line.result(), payment);
        }
        PaymentRequest stored = record(payment, line.amount(), line.externalId());
        return update(line, resultOf(stored, line.externalId()), stored);
    }

    private static ReconciledLine update(ReconciledLine line, ReconciledLine.Result result,
                                         PaymentRequest payment) {
        return new ReconciledLine(result, line.lineNumber(), line.date(), line.narration(), line.amount(),
                line.externalId(), payment);
    }

    /**
     * Marks the payment of a {@link ReconciledLine.Result#MATCHED} line as paid, after an admin looked
     * at it. Prefer this to {@link PaymentService#confirmManually}: it remembers the line, so the next
     * overlapping statement doesn't report a double payment. Confirming a line twice is harmless.
     *
     * @param line a line from {@link #reconcile}. Keep it on the server; don't accept its values from
     *             a browser
     * @return the request as it is stored now. Check its status: it needs review instead of being
     *         {@code PAID} if it has expired or got another payment since
     * @throws QrIvoException if the line is not a match
     */
    public PaymentRequest confirm(ReconciledLine line) {
        if (line.result() != ReconciledLine.Result.MATCHED) {
            throw new QrIvoException("Only a MATCHED line can be confirmed, but this one is " + line.result());
        }
        return record(line.payment(), line.amount(), line.externalId());
    }

    private PaymentRequest record(PaymentRequest payment, BigDecimal amount, String externalId) {
        return payments.markPaid(payment.reference(), amount, PaymentSource.BANK_STATEMENT, externalId);
    }

    private ReconciledLine check(Credit credit, Set<String> seen) {
        List<PaymentRequest> found = findPayments(credit.narration());
        if (found.size() != 1) {
            return credit.result(found.isEmpty()
                    ? ReconciledLine.Result.UNMATCHED : ReconciledLine.Result.AMBIGUOUS, null);
        }
        PaymentRequest payment = found.get(0);
        if (payment.hasPayment(credit.externalId())) {
            return credit.result(ReconciledLine.Result.ALREADY_RECORDED, payment);
        }
        boolean first = seen.add(payment.id());
        if (!first && payment.status() != PaymentStatus.CANCELLED) {
            return credit.result(ReconciledLine.Result.DUPLICATE, payment);
        }
        PaymentReview.Reason problem = payments.problemWith(payment, credit.amount());
        return credit.result(problem == null ? ReconciledLine.Result.MATCHED : resultOf(problem), payment);
    }

    /** Reads the outcome from what was stored, so it is right even if a webhook came in meanwhile. */
    private static ReconciledLine.Result resultOf(PaymentRequest stored, String externalId) {
        return stored.reviews().stream()
                .filter(review -> review.externalId().equals(externalId))
                .findFirst()
                .map(review -> resultOf(review.reason()))
                .orElse(ReconciledLine.Result.MATCHED);
    }

    private static ReconciledLine.Result resultOf(PaymentReview.Reason reason) {
        return switch (reason) {
            case AMOUNT_MISMATCH -> ReconciledLine.Result.AMOUNT_MISMATCH;
            case LATE_PAYMENT -> ReconciledLine.Result.LATE;
            case DUPLICATE_PAYMENT -> ReconciledLine.Result.DUPLICATE;
            case PAID_AFTER_CANCEL -> ReconciledLine.Result.PAID_AFTER_CANCEL;
        };
    }

    /**
     * The different payments whose reference is a whole word of the narration. Joining words, or
     * accepting part of a reference, would be guessing.
     */
    private List<PaymentRequest> findPayments(String narration) {
        Map<String, PaymentRequest> found = new LinkedHashMap<>();
        Matcher words = WORD.matcher(narration);
        while (words.find()) {
            String word = words.group();
            if (word.length() < ReferenceGenerator.DEFAULT_RANDOM_LENGTH
                    || word.length() > UpiValidator.MAX_REF_LENGTH) {
                continue;
            }
            payments.findByReference(word)
                    // Some banks change the case. Generated characters are always upper case.
                    .or(() -> payments.findByReference(word.toUpperCase(Locale.ROOT)))
                    .ifPresent(payment -> found.put(payment.id(), payment));
        }
        return List.copyOf(found.values());
    }

    // ---- reading one row ----

    private record Credit(int lineNumber, LocalDate date, String narration, BigDecimal amount,
                          String externalId) {

        ReconciledLine result(ReconciledLine.Result result, PaymentRequest payment) {
            return new ReconciledLine(result, lineNumber, date, narration, amount, externalId, payment);
        }
    }

    /** Empty if no money came in. */
    private static Optional<Credit> read(StatementCsv.Row row, StatementMapping mapping,
                                         Map<String, Integer> sameLines) {
        if (row.cells().size() < mapping.lastColumn()) {
            throw new QrIvoException("Row has " + row.cells().size() + " columns; expected at least "
                    + mapping.lastColumn());
        }
        if (mapping.typeColumn() > 0
                && !row.cell(mapping.typeColumn()).equalsIgnoreCase(mapping.creditType())) {
            return Optional.empty();
        }
        BigDecimal amount = creditAmount(row.cell(mapping.amountColumn()));
        if (amount == null) {
            return Optional.empty();
        }
        LocalDate date = date(row.cell(mapping.dateColumn()), mapping);
        String narration = row.cell(mapping.narrationColumn());

        // The bank's transaction number is usually part of the narration. Two lines that are equal in
        // everything are two payments, so they are numbered.
        String content = date + "|" + amount.toPlainString() + "|" + narration.replaceAll("\\s+", " ");
        int number = sameLines.merge(content, 1, Integer::sum);
        return Optional.of(new Credit(row.lineNumber(), date, narration, amount,
                "stmt-" + hash(content + "|" + number)));
    }

    /** {@code null} if the cell is empty, zero or a debit. */
    private static BigDecimal creditAmount(String cell) {
        if (cell.isEmpty() || cell.equals("-")) {
            return null;
        }
        String text = CURRENCY.matcher(cell).replaceFirst("");
        Matcher direction = DIRECTION.matcher(text);
        boolean debit = false;
        if (direction.find()) {
            debit = direction.group(1).equalsIgnoreCase("Dr");
            text = text.substring(0, direction.start());
        }
        Matcher number = AMOUNT.matcher(text);
        if (!number.matches()) {
            throw new QrIvoException("Can't read the amount; expected e.g. 1,499.00");
        }
        BigDecimal amount = new BigDecimal(
                number.group(2).replace(",", "") + Objects.toString(number.group(3), ""));
        if (debit || number.group(1).equals("-") || amount.signum() == 0) {
            return null;
        }
        List<String> errors = new ArrayList<>();
        Checks.amount("Amount", amount, errors);
        if (!errors.isEmpty()) {
            throw new QrIvoException(errors.get(0));
        }
        return amount.setScale(2);
    }

    private static LocalDate date(String cell, StatementMapping mapping) {
        try {
            return LocalDate.parse(cell, mapping.dateFormat());
        } catch (DateTimeParseException e) {
            throw new QrIvoException("Can't read the date with the configured date format");
        }
    }

    private static String hash(String content) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(content.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 16);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Every Java runtime has SHA-256", e);
        }
    }
}
