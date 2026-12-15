package io.github.tejes49.qrivo.payments;

import java.util.List;

/**
 * What {@link StatementReconciler#reconcile} found in one statement. Immutable. Nothing is stored until
 * it is given to {@link StatementReconciler#apply(ReconciliationReport)}.
 *
 * @param lines       every credit line, in file order
 * @param problems    rows that could not be read. Headings and totals between the transactions end up
 *                    here too, but if most rows do, the {@link StatementMapping} is wrong
 * @param skippedRows rows without money coming in: debits, and rows without an amount
 */
public record ReconciliationReport(List<ReconciledLine> lines, List<Problem> problems, int skippedRows) {

    /**
     * A row that could not be read.
     *
     * @param lineNumber where it starts in the file, counted from 1
     * @param message    what is wrong and what was expected
     */
    public record Problem(int lineNumber, String message) {
    }

    /** Copies the lists. */
    public ReconciliationReport {
        lines = List.copyOf(lines);
        problems = List.copyOf(problems);
    }

    /**
     * Returns the lines with one outcome, e.g. every match an admin should confirm.
     *
     * @param result the outcome
     * @return the lines, in file order
     */
    public List<ReconciledLine> lines(ReconciledLine.Result result) {
        return lines.stream().filter(line -> line.result() == result).toList();
    }
}
