package io.github.tejes49.qrivo.payments;

import io.github.tejes49.qrivo.core.Payee;
import io.github.tejes49.qrivo.core.QrIvoException;
import io.github.tejes49.qrivo.payments.ReconciledLine.Result;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static io.github.tejes49.qrivo.payments.PaymentStatus.CANCELLED;
import static io.github.tejes49.qrivo.payments.PaymentStatus.NEEDS_REVIEW;
import static io.github.tejes49.qrivo.payments.PaymentStatus.PAID;
import static io.github.tejes49.qrivo.payments.PaymentStatus.PENDING;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StatementReconcilerTest {

    private static final Instant NOW = Instant.parse("2027-01-11T12:00:00Z");
    private static final String A = "BKA1A1A1A1A1A1A1A1A1A1";
    private static final String B = "BKB2B2B2B2B2B2B2B2B2B2";
    private static final String C = "BKC3C3C3C3C3C3C3C3C3C3";
    private static final String D = "BKD4D4D4D4D4D4D4D4D4D4";
    private static final String E = "BKE5E5E5E5E5E5E5E5E5E5";
    private static final String F = "BKF6F6F6F6F6F6F6F6F6F6";

    private static final StatementMapping SIMPLE = StatementMapping.builder()
            .dateColumn(1).dateFormat("dd/MM/yyyy").narrationColumn(2).amountColumn(3).build();

    private final PaymentStore store = new InMemoryPaymentStore();
    private final List<String> paidOrders = new ArrayList<>();
    private final PaymentService payments = PaymentService
            .builder(store, id -> Optional.of(Payee.builder("shop").vpa("shop@okaxis").name("Shop").build()))
            .clock(Clock.fixed(NOW, ZoneOffset.UTC))
            .listener(new PaymentListener() {
                @Override
                public void onPaid(PaymentRequest payment) {
                    paidOrders.add(payment.orderId());
                }
            })
            .build();
    private final StatementReconciler reconciler = new StatementReconciler(payments);
    private final StatementReconciler automatic = new StatementReconciler(payments, true);

    private void request(String reference, String amount, Duration expiresIn) {
        assertThat(store.save(PaymentRequest.pending("id-" + reference, "order-" + reference, "shop",
                new BigDecimal(amount), reference, null, NOW.minus(Duration.ofDays(2)), NOW.plus(expiresIn)))).isTrue();
    }

    private void request(String reference, String amount) {
        request(reference, amount, Duration.ofDays(1));
    }

    private PaymentRequest stored(String reference) {
        return store.findByReference(reference).orElseThrow();
    }

    private static ReconciliationReport run(StatementReconciler r, String csv) {
        return run(r, csv, SIMPLE);
    }

    private static ReconciliationReport run(StatementReconciler r, String csv, StatementMapping mapping) {
        try {
            return r.reconcile(new ByteArrayInputStream(csv.getBytes(mapping.charset())), mapping);
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    private static List<Result> results(ReconciliationReport report) {
        return results(report.lines());
    }

    private static List<Result> results(List<ReconciledLine> lines) {
        return lines.stream().map(ReconciledLine::result).toList();
    }

    /** Both steps. */
    private static List<Result> runAndApply(StatementReconciler r, String csv) {
        return results(r.apply(run(r, csv)));
    }

    private List<PaymentRequest> everythingStored() {
        return Stream.of(A, B, C, D, E, F).map(store::findByReference).flatMap(Optional::stream).toList();
    }

    private ReconciliationReport sample(StatementReconciler r, String name, StatementMapping mapping) throws IOException {
        try (InputStream in = getClass().getResourceAsStream("/statements/" + name)) {
            return r.reconcile(in, mapping);
        }
    }

    private static String line(String reference, String amount) {
        return "10/01/2027,UPI/CR/700000000001/ASHA/" + reference + "," + amount + "\n";
    }

    // ---- sample statements ----

    private static final StatementMapping WITHDRAWAL_DEPOSIT = StatementMapping.builder().skipRows(4)
            .dateColumn(1).dateFormat("dd/MM/yy").narrationColumn(2).amountColumn(5).build();

    private void requestsForSamples() {
        request(A, "499");
        request(B, "123456.50");
        request(C, "300");
        request(D, "100", Duration.ofHours(-1));
        request(E, "200");
        request(F, "200");
    }

    @Test
    void sampleWithSeparateDepositColumn() throws IOException {
        requestsForSamples();
        List<PaymentRequest> before = everythingStored();
        ReconciliationReport report = sample(reconciler, "made-up-withdrawal-deposit.csv", WITHDRAWAL_DEPOSIT);
        assertThat(everythingStored()).isEqualTo(before);

        assertThat(results(report)).containsExactly(Result.MATCHED, Result.MATCHED, Result.AMOUNT_MISMATCH,
                Result.LATE, Result.AMBIGUOUS, Result.UNMATCHED, Result.UNMATCHED, Result.UNMATCHED);
        assertThat(report.lines()).extracting(ReconciledLine::lineNumber)
                .containsExactly(5, 6, 8, 9, 10, 11, 13, 14);
        assertThat(report.lines().get(1).amount()).isEqualByComparingTo("123456.50");
        assertThat(report.lines().get(7).date()).isEqualTo(LocalDate.of(2027, 1, 11));
        assertThat(report.skippedRows()).isEqualTo(1);
        assertThat(report.problems()).containsExactly(
                new ReconciliationReport.Problem(16, "Can't read the date with the configured date format"));

        // Applying stores the problems, but pays nothing: that needs an admin.
        assertThat(results(reconciler.apply(report))).isEqualTo(results(report));
        assertThat(stored(A).status()).isEqualTo(PENDING);
        assertThat(stored(B).status()).isEqualTo(PENDING);
        assertThat(stored(C).status()).isEqualTo(NEEDS_REVIEW);
        assertThat(stored(D).status()).isEqualTo(NEEDS_REVIEW);
        assertThat(stored(E).status()).isEqualTo(PENDING);
        assertThat(stored(F).status()).isEqualTo(PENDING);
        assertThat(paidOrders).isEmpty();
    }

    @Test
    void sampleWithTypeColumnAndLowerCaseReferences() throws IOException {
        requestsForSamples();
        StatementMapping mapping = StatementMapping.builder().skipRows(1).dateColumn(1).dateFormat("dd-MMM-yyyy")
                .narrationColumn(3).amountColumn(4).creditType(5, "CR").build();
        ReconciliationReport report = sample(automatic, "made-up-amount-and-type.csv", mapping);
        assertThat(results(report)).containsExactly(Result.MATCHED, Result.MATCHED, Result.UNMATCHED);
        assertThat(report.skippedRows()).isEqualTo(1);
        assertThat(report.problems()).isEmpty();
        assertThat(paidOrders).isEmpty();
        automatic.apply(report);
        assertThat(paidOrders).containsExactly("order-" + A, "order-" + C);
    }

    @Test
    void sampleWithPipesAndDirectionInTheAmount() throws IOException {
        requestsForSamples();
        StatementMapping mapping = StatementMapping.builder().skipRows(1).delimiter('|').dateColumn(2)
                .dateFormat("dd/MM/yyyy HH:mm:ss").narrationColumn(1).amountColumn(3).build();
        ReconciliationReport report = sample(reconciler, "made-up-pipes.csv", mapping);
        assertThat(results(report)).containsExactly(Result.MATCHED, Result.MATCHED);
        assertThat(report.lines()).extracting(ReconciledLine::lineNumber).containsExactly(2, 5);
        assertThat(report.skippedRows()).isEqualTo(2);
        assertThat(report.problems()).isEmpty();
    }

    // ---- step 1 changes nothing, step 2 does ----

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void reconcileNeverChangesAnything(boolean autoConfirm) {
        request(A, "499");                                  // match, then a duplicate
        request(B, "499");                                  // wrong amount
        request(C, "499", Duration.ofHours(-1));            // late, not expired by the job yet
        request(D, "499");
        payments.cancel("id-" + D);                         // paid after cancel
        request(E, "499");
        payments.markPaid(E, new BigDecimal("499"), PaymentSource.GATEWAY_WEBHOOK, "pay_1");    // paid twice
        paidOrders.clear();
        List<PaymentRequest> before = everythingStored();

        ReconciliationReport report = run(new StatementReconciler(payments, autoConfirm), line(A, "499")
                + line(A, "499") + line(B, "1") + line(C, "499") + line(D, "499") + line(E, "499"));

        assertThat(results(report)).containsExactly(Result.MATCHED, Result.DUPLICATE, Result.AMOUNT_MISMATCH,
                Result.LATE, Result.PAID_AFTER_CANCEL, Result.DUPLICATE);
        assertThat(everythingStored()).isEqualTo(before);
        assertThat(paidOrders).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void applyingTheSameReportTwiceIsSafe(boolean autoConfirm) throws IOException {
        requestsForSamples();
        StatementReconciler r = new StatementReconciler(payments, autoConfirm);
        ReconciliationReport report = sample(r, "made-up-withdrawal-deposit.csv", WITHDRAWAL_DEPOSIT);
        assertThat(results(r.apply(report))).isEqualTo(results(report));
        List<PaymentRequest> after = everythingStored();

        Result match = autoConfirm ? Result.ALREADY_RECORDED : Result.MATCHED;
        assertThat(results(r.apply(report))).containsExactly(match, match, Result.ALREADY_RECORDED,
                Result.ALREADY_RECORDED, Result.AMBIGUOUS, Result.UNMATCHED, Result.UNMATCHED, Result.UNMATCHED);
        assertThat(everythingStored()).isEqualTo(after);
        assertThat(paidOrders).hasSize(autoConfirm ? 2 : 0);
    }

    @Test
    void applyingTheSameReportAtTheSameTimeIsSafe() {
        request(A, "499");
        request(B, "499");
        ReconciliationReport report = run(automatic, line(A, "499") + line(B, "1"));
        IntStream.range(0, 50).parallel().forEach(i -> automatic.apply(report));
        assertThat(stored(A).status()).isEqualTo(PAID);
        assertThat(stored(A).reviews()).isEmpty();
        assertThat(stored(B).reviews()).hasSize(1);
        assertThat(paidOrders).containsExactly("order-" + A);
    }

    @Test
    void onlySelectedLinesAreApplied() {
        request(A, "499");
        request(B, "499");
        request(C, "499");
        ReconciliationReport report = run(automatic, line(A, "499") + line(B, "499") + line(C, "1"));
        automatic.apply(report.lines(Result.AMOUNT_MISMATCH));
        assertThat(stored(C).status()).isEqualTo(NEEDS_REVIEW);
        assertThat(paidOrders).isEmpty();
        assertThat(automatic.apply(List.of(report.lines().get(1)))).extracting(ReconciledLine::payment)
                .containsExactly(stored(B));
        assertThat(stored(A).status()).isEqualTo(PENDING);
        assertThat(paidOrders).containsExactly("order-" + B);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aDuplicateLineNeverPaysTheRequestItself(boolean autoConfirm) {
        request(A, "499");
        StatementReconciler r = new StatementReconciler(payments, autoConfirm);
        ReconciliationReport report = run(r, line(A, "499") + line(A, "499"));
        assertThat(results(r.apply(report.lines(Result.DUPLICATE)))).containsExactly(Result.DUPLICATE);
        assertThat(stored(A).status()).isEqualTo(PENDING);
        assertThat(paidOrders).isEmpty();
    }

    @Test
    void applyChecksAgainWhatChangedSinceTheReport() {
        request(A, "499");
        request(B, "499");
        ReconciliationReport report = run(automatic, line(A, "499") + line(B, "499"));
        payments.markPaid(A, new BigDecimal("499"), PaymentSource.GATEWAY_WEBHOOK, "pay_1");
        payments.cancel("id-" + B);
        assertThat(results(automatic.apply(report))).containsExactly(Result.DUPLICATE, Result.PAID_AFTER_CANCEL);
        assertThat(stored(A).status()).isEqualTo(PAID);
        assertThat(stored(A).confirmation().externalId()).isEqualTo("pay_1");
        assertThat(stored(B).status()).isEqualTo(CANCELLED);
    }

    @Test
    void aMatchThatExpiredBeforeApplyingNeedsReview() {
        request(A, "499");
        ReconciliationReport report = run(automatic, line(A, "499"));
        payments.expireOverdue(NOW.plus(Duration.ofDays(2)));
        assertThat(results(automatic.apply(report))).containsExactly(Result.LATE);
        assertThat(stored(A).status()).isEqualTo(NEEDS_REVIEW);
    }

    // ---- confirming ----

    @Test
    void autoConfirmPaysOnlyMatchedLines() throws IOException {
        requestsForSamples();
        List<ReconciledLine> applied =
                automatic.apply(sample(automatic, "made-up-withdrawal-deposit.csv", WITHDRAWAL_DEPOSIT));
        assertThat(paidOrders).containsExactly("order-" + A, "order-" + B);
        ReconciledLine first = applied.get(0);
        assertThat(first.payment()).isEqualTo(stored(A));
        assertThat(stored(A).confirmation())
                .isEqualTo(new PaymentConfirmation(PaymentSource.BANK_STATEMENT, first.externalId(), null));
        assertThat(stored(C).status()).isEqualTo(NEEDS_REVIEW);
        assertThat(stored(D).status()).isEqualTo(NEEDS_REVIEW);
    }

    @Test
    void adminConfirmsAMatchAndTheNextStatementKnowsIt() {
        request(A, "499");
        ReconciledLine match = run(reconciler, line(A, "499.00")).lines().get(0);
        assertThat(match.payment().status()).isEqualTo(PENDING);
        assertThat(reconciler.confirm(match).status()).isEqualTo(PAID);
        assertThat(reconciler.confirm(match).reviews()).isEmpty();
        assertThat(paidOrders).containsExactly("order-" + A);

        // An overlapping statement with more rows before it and other spacing in the narration.
        ReconciliationReport again = run(reconciler, "09/01/2027,OTHER,5.00\n" + line(A, "499"));
        assertThat(results(again)).containsExactly(Result.UNMATCHED, Result.ALREADY_RECORDED);
        assertThat(stored(A).reviews()).isEmpty();
    }

    @Test
    void onlyMatchesCanBeConfirmed() {
        request(A, "499");
        ReconciledLine wrong = run(reconciler, line(A, "4.99")).lines().get(0);
        assertThatThrownBy(() -> reconciler.confirm(wrong)).isInstanceOf(QrIvoException.class)
                .hasMessageContaining("AMOUNT_MISMATCH");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void readingTheSameStatementTwiceRecordsNothingNew(boolean autoConfirm) throws IOException {
        requestsForSamples();
        StatementReconciler r = new StatementReconciler(payments, autoConfirm);
        r.apply(sample(r, "made-up-withdrawal-deposit.csv", WITHDRAWAL_DEPOSIT));
        List<PaymentRequest> before = everythingStored();
        ReconciliationReport again = sample(r, "made-up-withdrawal-deposit.csv", WITHDRAWAL_DEPOSIT);
        r.apply(again);
        assertThat(everythingStored()).isEqualTo(before);
        Result first = autoConfirm ? Result.ALREADY_RECORDED : Result.MATCHED;
        assertThat(results(again)).startsWith(first, first, Result.ALREADY_RECORDED, Result.ALREADY_RECORDED);
    }

    // ---- double payments and settled requests ----

    @Test
    void twoEqualLinesAreTwoPayments() {
        request(A, "499");
        assertThat(runAndApply(automatic, line(A, "499") + line(A, "499")))
                .containsExactly(Result.MATCHED, Result.DUPLICATE);
        assertThat(stored(A).status()).isEqualTo(PAID);
        assertThat(stored(A).reviews()).hasSize(1);
        assertThat(paidOrders).hasSize(1);
    }

    @Test
    void secondPaymentInTheFileIsStoredOnceTheFirstIsConfirmed() {
        request(A, "499");
        ReconciliationReport report = run(reconciler, line(A, "499") + line(A, "499"));
        assertThat(results(reconciler.apply(report))).containsExactly(Result.MATCHED, Result.DUPLICATE);
        assertThat(stored(A).status()).isEqualTo(PENDING);
        reconciler.confirm(report.lines().get(0));
        assertThat(results(reconciler.apply(report))).containsExactly(Result.ALREADY_RECORDED, Result.DUPLICATE);
        assertThat(stored(A).status()).isEqualTo(PAID);
        assertThat(stored(A).reviews()).hasSize(1);
    }

    @Test
    void paymentForACancelledRequestIsFlagged() {
        request(A, "499");
        payments.cancel("id-" + A);
        assertThat(runAndApply(automatic, line(A, "499"))).containsExactly(Result.PAID_AFTER_CANCEL);
        assertThat(stored(A).status()).isEqualTo(CANCELLED);
        assertThat(stored(A).reviews()).hasSize(1);
    }

    @Test
    void lateIsNeverPaidWhetherOrNotTheExpiryJobRan() {
        request(A, "499", Duration.ofHours(-1));
        request(B, "499", Duration.ofHours(-1));
        payments.expireOverdue(NOW.minus(Duration.ofMinutes(30)));
        request(C, "499", Duration.ofHours(-1));
        assertThat(runAndApply(automatic, line(A, "499") + line(C, "499"))).containsExactly(Result.LATE, Result.LATE);
        assertThat(stored(A).status()).isEqualTo(NEEDS_REVIEW);
        assertThat(stored(C).status()).isEqualTo(NEEDS_REVIEW);
        assertThat(paidOrders).isEmpty();
    }

    // ---- no guessing ----

    @ParameterizedTest
    @ValueSource(strings = {
            "BKA1A1A1A1A1 A1A1A1A1A1",              // wrapped by the bank as a space
            "\"BKA1A1A1A1A1\nA1A1A1A1A1\"",         // wrapped as a line break
            "BKA1A1A1A1A1-A1A1A1A1A1",
            "BKA1A1A1A1A1A1A1A1A1A",                // last character cut off
            "BKA1A1A1A1A1A1A1A1A1A1X",              // one character too many
            "XBKA1A1A1A1A1A1A1A1A1A1"})
    void brokenReferencesAreNotMatched(String narration) {
        request(A, "499");
        assertThat(runAndApply(automatic, "10/01/2027," + narration + ",499\n")).containsExactly(Result.UNMATCHED);
        assertThat(stored(A).status()).isEqualTo(PENDING);
    }

    @Test
    void sameReferenceTwiceInOneLineIsNotAmbiguous() {
        request(A, "499");
        assertThat(results(run(reconciler, line(A + "/" + A.toLowerCase(), "499")))).containsExactly(Result.MATCHED);
    }

    @Test
    void unknownReferenceNextToAKnownOneIsIgnored() {
        request(A, "499");
        assertThat(results(run(reconciler, line(A + "/" + B, "499")))).containsExactly(Result.MATCHED);
    }

    // ---- reading cells ----

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "499|499", "499.5|499.50", "499.000|499", "1499.00|1499", "\"1,499.00\"|1499", "\"1,23,456.00\"|123456",
            "\"123,456.00\"|123456", "+499|499", "₹499|499", "Rs.499|499", "INR 499.00CR|499", " 499.00 Cr. |499"})
    void readsAmounts(String cell, String expected) {
        ReconciliationReport report = run(reconciler, "10/01/2027,x," + cell + "\n");
        assertThat(report.problems()).isEmpty();
        assertThat(report.lines().get(0).amount()).isEqualByComparingTo(expected);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "-", "0", "0.00", "-499", "499 Dr", "499.00(DR)"})
    void skipsRowsWithoutMoneyComingIn(String cell) {
        ReconciliationReport report = run(reconciler, "10/01/2027,x," + cell + "\n");
        assertThat(report.lines()).isEmpty();
        assertThat(report.problems()).isEmpty();
        assertThat(report.skippedRows()).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"499,00\"", "\"1.499,00\"", "4 99", "1E+999999999", "499.005", "abc", "100000000", "٤٩٩",
            "999999999999999999999999999999999999"})
    void neverGuessesAnAmount(String cell) {
        ReconciliationReport report = run(reconciler, "10/01/2027,x," + cell + "\n");
        assertThat(report.lines()).isEmpty();
        assertThat(report.problems()).hasSize(1);
        assertThat(report.problems().get(0).lineNumber()).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"31/02/2027", "01/13/2027", "2027-01-10", "", "10/01/27"})
    void badDatesAreReported(String date) {
        ReconciliationReport report = run(reconciler, date + ",x,499\n10/01/2027,y,5\n");
        assertThat(report.problems()).hasSize(1);
        assertThat(report.lines()).hasSize(1);
    }

    @Test
    void shortRowsAndBlankRows() {
        ReconciliationReport report = run(reconciler, "\n,,\nEnd of statement\n10/01/2027,x,5");
        assertThat(report.lines()).extracting(ReconciledLine::lineNumber).containsExactly(4);
        assertThat(report.problems()).containsExactly(
                new ReconciliationReport.Problem(3, "Row has 1 columns; expected at least 3"));
        assertThat(report.skippedRows()).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"\n", "\r\n", "\r"})
    void everyLineEndingWorks(String lineBreak) {
        ReconciliationReport report = run(reconciler,
                "10/01/2027,\"a \"\"b\"\", c\",1" + lineBreak + "10/01/2027,\"d" + lineBreak + "e\",2" + lineBreak + "10/01/2027,f,3");
        assertThat(report.lines()).extracting(ReconciledLine::lineNumber).containsExactly(1, 2, 4);
        assertThat(report.lines().get(0).narration()).isEqualTo("a \"b\", c");
        assertThat(report.lines().get(1).narration()).isEqualTo("d" + lineBreak + "e");
    }

    @Test
    void otherEncodingsWork() {
        request(A, "499");
        StatementMapping utf16 = StatementMapping.builder().charset(StandardCharsets.UTF_16).dateColumn(1)
                .dateFormat("dd/MM/yyyy").narrationColumn(2).amountColumn(3).build();
        assertThat(results(run(reconciler, line(A, "₹499"), utf16))).containsExactly(Result.MATCHED);
    }

    @Test
    void unreadableFilesChangeNothing() {
        request(A, "499");
        assertThatThrownBy(() -> run(automatic, line(A, "499") + "10/01/2027,\"open,5\n"))
                .isInstanceOf(QrIvoException.class).hasMessageContaining("quote opened on line 2");
        assertThatThrownBy(() -> automatic.reconcile(new ByteArrayInputStream(new byte[20 * 1024 * 1024 + 1]), SIMPLE))
                .isInstanceOf(QrIvoException.class).hasMessageContaining("too large");
        assertThat(stored(A).status()).isEqualTo(PENDING);
    }

    @Test
    void emptyFileOrTooManySkippedRows() {
        assertThat(run(reconciler, "").lines()).isEmpty();
        StatementMapping skipAll = StatementMapping.builder().skipRows(99).dateColumn(1).dateFormat("dd/MM/yyyy")
                .narrationColumn(2).amountColumn(3).build();
        assertThat(run(reconciler, line(A, "1"), skipAll).lines()).isEmpty();
    }

    // ---- mapping ----

    @Test
    void mappingReportsEveryProblemTogether() {
        assertThatThrownBy(() -> StatementMapping.builder().skipRows(-1).narrationColumn(2).amountColumn(2)
                .creditType(0, " ").delimiter('"').dateFormat("bad {").build())
                .isInstanceOfSatisfying(QrIvoException.class, e -> assertThat(e.getErrors()).hasSize(7));
        assertThatThrownBy(() -> StatementMapping.builder().dateColumn(1).narrationColumn(2).amountColumn(3).build())
                .isInstanceOf(QrIvoException.class).hasMessageContaining("Date format must be set");
    }
}
