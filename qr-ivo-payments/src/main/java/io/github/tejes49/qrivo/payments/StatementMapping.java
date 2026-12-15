package io.github.tejes49.qrivo.payments;

import io.github.tejes49.qrivo.core.QrIvoException;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Tells {@link StatementReconciler} how to read your bank's CSV file. Immutable and thread-safe.
 *
 * <pre>{@code
 * // Date,Narration,Ref No,Withdrawal,Deposit,Balance
 * StatementMapping mapping = StatementMapping.builder()
 *         .skipRows(1)
 *         .dateColumn(1).dateFormat("dd/MM/yyyy")
 *         .narrationColumn(2)
 *         .amountColumn(5)
 *         .build();
 * }</pre>
 *
 * <p>Columns are counted from 1, like in a spreadsheet. Every bank has its own format, and it can
 * change, so check a real statement of your bank first.
 */
public final class StatementMapping {

    private final int skipRows;
    private final int dateColumn;
    private final int narrationColumn;
    private final int amountColumn;
    private final int typeColumn;
    private final String creditType;
    private final DateTimeFormatter dateFormat;
    private final char delimiter;
    private final Charset charset;

    private StatementMapping(Builder b, DateTimeFormatter dateFormat) {
        this.skipRows = b.skipRows;
        this.dateColumn = b.dateColumn;
        this.narrationColumn = b.narrationColumn;
        this.amountColumn = b.amountColumn;
        this.typeColumn = b.typeColumn;
        this.creditType = b.creditType;
        this.dateFormat = dateFormat;
        this.delimiter = b.delimiter;
        this.charset = b.charset;
    }

    /**
     * Starts building a mapping.
     *
     * @return a new builder
     */
    public static Builder builder() {
        return new Builder();
    }

    int skipRows() {
        return skipRows;
    }

    int dateColumn() {
        return dateColumn;
    }

    int narrationColumn() {
        return narrationColumn;
    }

    int amountColumn() {
        return amountColumn;
    }

    /** 0 if there is none. */
    int typeColumn() {
        return typeColumn;
    }

    String creditType() {
        return creditType;
    }

    DateTimeFormatter dateFormat() {
        return dateFormat;
    }

    char delimiter() {
        return delimiter;
    }

    Charset charset() {
        return charset;
    }

    int lastColumn() {
        return Math.max(Math.max(dateColumn, narrationColumn), Math.max(amountColumn, typeColumn));
    }

    /** Builder for {@link StatementMapping}. Not thread-safe. */
    public static final class Builder {

        private int skipRows;
        private int dateColumn;
        private int narrationColumn;
        private int amountColumn;
        private int typeColumn;
        private String creditType;
        private String datePattern;
        private char delimiter = ',';
        private Charset charset = StandardCharsets.UTF_8;

        private Builder() {
        }

        /**
         * Sets how many rows come before the first transaction: account details, blank rows and the
         * column headings. Default: 0.
         *
         * @param skipRows number of rows
         * @return this builder
         */
        public Builder skipRows(int skipRows) {
            this.skipRows = skipRows;
            return this;
        }

        /**
         * Sets the column with the transaction date (required).
         *
         * @param column counted from 1
         * @return this builder
         */
        public Builder dateColumn(int column) {
            this.dateColumn = column;
            return this;
        }

        /**
         * Sets how dates are written (required), as a {@link DateTimeFormatter} pattern with English
         * month names, e.g. {@code dd/MM/yyyy}, {@code dd-MMM-yy} or {@code dd/MM/yyyy HH:mm:ss}.
         *
         * @param pattern the pattern
         * @return this builder
         */
        public Builder dateFormat(String pattern) {
            this.datePattern = pattern;
            return this;
        }

        /**
         * Sets the column with the narration, also called description or particulars (required).
         *
         * @param column counted from 1
         * @return this builder
         */
        public Builder narrationColumn(int column) {
            this.narrationColumn = column;
            return this;
        }

        /**
         * Sets the column with the money that came in, also called deposit or credit (required). If
         * the bank has one amount column for both directions, also set {@link #creditType}, unless
         * debits are negative or end in {@code Dr}.
         *
         * @param column counted from 1
         * @return this builder
         */
        public Builder amountColumn(int column) {
            this.amountColumn = column;
            return this;
        }

        /**
         * Sets the column that says whether a row is a credit. Rows with any other value are skipped.
         *
         * @param column counted from 1
         * @param value  what the column says for money coming in, e.g. {@code CR}; case is ignored
         * @return this builder
         */
        public Builder creditType(int column, String value) {
            this.typeColumn = column;
            this.creditType = value == null ? "" : value.strip();
            return this;
        }

        /**
         * Sets the character between columns. Default: a comma.
         *
         * @param delimiter e.g. {@code ';'}, {@code '|'} or {@code '\t'}
         * @return this builder
         */
        public Builder delimiter(char delimiter) {
            this.delimiter = delimiter;
            return this;
        }

        /**
         * Sets the file's encoding. Default: UTF-8.
         *
         * @param charset the encoding
         * @return this builder
         */
        public Builder charset(Charset charset) {
            this.charset = Objects.requireNonNull(charset, "charset");
            return this;
        }

        /**
         * Checks the settings and creates the mapping.
         *
         * @return the mapping
         * @throws QrIvoException listing every problem found
         */
        public StatementMapping build() {
            List<String> errors = new ArrayList<>();
            if (skipRows < 0) {
                errors.add("Rows to skip must not be negative");
            }
            List<Integer> used = new ArrayList<>();
            column("Date", dateColumn, used, errors);
            column("Narration", narrationColumn, used, errors);
            column("Amount", amountColumn, used, errors);
            if (creditType != null) {
                column("Credit type", typeColumn, used, errors);
                if (creditType.isEmpty()) {
                    errors.add("Credit type value must not be blank, e.g. CR");
                }
            }
            if (delimiter == '"' || delimiter == '\n' || delimiter == '\r') {
                errors.add("Delimiter must not be a quote or a line break");
            }
            DateTimeFormatter format = parsePattern(datePattern, errors);
            Checks.throwIfAny("Invalid statement mapping", errors);
            return new StatementMapping(this, format);
        }

        private static void column(String label, int column, List<Integer> used, List<String> errors) {
            if (column < 1) {
                errors.add(label + " column must be set, counted from 1");
            } else if (used.contains(column)) {
                errors.add(label + " column " + column + " is already used for something else");
            } else {
                used.add(column);
            }
        }

        private static DateTimeFormatter parsePattern(String pattern, List<String> errors) {
            if (pattern == null || pattern.isBlank()) {
                errors.add("Date format must be set, e.g. dd/MM/yyyy");
                return null;
            }
            try {
                // Strict, so 31/02 is an error. Strict parsing needs 'u' for the year instead of 'y'.
                return new DateTimeFormatterBuilder().parseCaseInsensitive()
                        .appendPattern(pattern.replace('y', 'u'))
                        .toFormatter(Locale.ENGLISH)
                        .withResolverStyle(ResolverStyle.STRICT);
            } catch (IllegalArgumentException e) {
                errors.add("Invalid date format '" + pattern + "'; expected e.g. dd/MM/yyyy");
                return null;
            }
        }
    }
}
