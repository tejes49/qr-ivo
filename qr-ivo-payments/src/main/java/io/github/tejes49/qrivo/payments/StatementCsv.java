package io.github.tejes49.qrivo.payments;

import io.github.tejes49.qrivo.core.QrIvoException;

import java.util.ArrayList;
import java.util.List;

/** A small CSV reader: quoted cells, doubled quotes, and line breaks inside quotes. */
final class StatementCsv {

    /**
     * One row.
     *
     * @param lineNumber where it starts in the file, counted from 1
     * @param cells      its cells, not trimmed
     */
    record Row(int lineNumber, List<String> cells) {

        /** The cell in a column counted from 1. */
        String cell(int column) {
            return cells.get(column - 1).strip();
        }

        boolean isBlank() {
            return cells.stream().allMatch(String::isBlank);
        }
    }

    private StatementCsv() {
    }

    static List<Row> parse(String text, char delimiter) {
        List<Row> rows = new ArrayList<>();
        List<String> cells = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        int line = 1;
        int rowLine = 1;
        int quoteLine = 0;
        boolean quoted = false;
        int i = text.startsWith("﻿") ? 1 : 0;      // byte order mark
        int rowStart = i;

        for (; i < text.length(); i++) {
            char c = text.charAt(i);
            boolean lineBreak = c == '\n' || (c == '\r' && !(i + 1 < text.length() && text.charAt(i + 1) == '\n'));
            if (lineBreak) {
                line++;
            }
            if (quoted) {
                if (c != '"') {
                    cell.append(c);
                } else if (i + 1 < text.length() && text.charAt(i + 1) == '"') {
                    cell.append('"');
                    i++;
                } else {
                    quoted = false;
                }
            } else if (c == '"' && cell.toString().isBlank()) {
                cell.setLength(0);
                quoted = true;
                quoteLine = line;
            } else if (c == delimiter) {
                cells.add(cell.toString());
                cell.setLength(0);
            } else if (lineBreak) {
                cells.add(cell.toString());
                cell.setLength(0);
                rows.add(new Row(rowLine, List.copyOf(cells)));
                cells.clear();
                rowLine = line;
                rowStart = i + 1;
            } else if (c != '\r') {
                cell.append(c);
            }
        }
        if (quoted) {
            throw new QrIvoException("Can't read the statement: the quote opened on line " + quoteLine
                    + " is never closed");
        }
        if (rowStart < text.length()) {                  // last line without a line break
            cells.add(cell.toString());
            rows.add(new Row(rowLine, List.copyOf(cells)));
        }
        return rows;
    }
}
