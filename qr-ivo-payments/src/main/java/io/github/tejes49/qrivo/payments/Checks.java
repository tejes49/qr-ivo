package io.github.tejes49.qrivo.payments;

import io.github.tejes49.qrivo.core.QrIvoException;
import io.github.tejes49.qrivo.core.UpiValidator;

import java.math.BigDecimal;
import java.util.List;
import java.util.regex.Pattern;

/** Input checks shared by this module. The length limits keep values storable in a database. */
final class Checks {

    static final int MAX_ORDER_ID_LENGTH = 100;
    static final int MAX_EXTERNAL_ID_LENGTH = 100;
    static final int MAX_NOTE_LENGTH = 500;

    private static final Pattern PRINTABLE_ASCII = Pattern.compile("^[!-~]+$");

    private Checks() {
    }

    static void notNull(String label, Object value, List<String> errors) {
        if (value == null) {
            errors.add(label + " must not be null");
        }
    }

    static void text(String label, String value, int maxLength, List<String> errors) {
        if (value == null || value.isBlank()) {
            errors.add(label + " must not be blank");
        } else if (value.length() > maxLength) {
            errors.add(label + " is " + value.length() + " chars; max is " + maxLength);
        }
    }

    static void orderId(String orderId, List<String> errors) {
        text("Order ID", orderId, MAX_ORDER_ID_LENGTH, errors);
        noControlCharacters("Order ID", orderId, errors);
    }

    /** The app's optional note. It may be longer than a link allows: the link gets a shorter one. */
    static void appNote(String note, List<String> errors) {
        if (note != null && !note.isBlank()) {
            text("Note", note, MAX_NOTE_LENGTH, errors);
            noControlCharacters("Note", note, errors);
        }
    }

    private static void noControlCharacters(String label, String value, List<String> errors) {
        if (value != null && value.chars().anyMatch(Character::isISOControl)) {
            errors.add(label + " must not contain control characters, e.g. line breaks");
        }
    }

    static void externalId(String externalId, List<String> errors) {
        int before = errors.size();
        text("External ID", externalId, MAX_EXTERNAL_ID_LENGTH, errors);
        if (errors.size() == before && !PRINTABLE_ASCII.matcher(externalId).matches()) {
            errors.add("External ID may contain only visible ASCII characters, without spaces");
        }
    }

    /** Never formats the amount: {@code 1E+999999999} written out would fill the memory. */
    static boolean amount(String label, BigDecimal amount, List<String> errors) {
        if (amount == null) {
            errors.add(label + " must not be null");
        } else if (amount.signum() <= 0) {
            errors.add(label + " must be greater than 0");
        } else if (amount.compareTo(UpiValidator.ABSOLUTE_MAX_AMOUNT) > 0) {
            errors.add(label + " is too large; max is "
                    + UpiValidator.ABSOLUTE_MAX_AMOUNT.toPlainString());
        } else if (amount.stripTrailingZeros().scale() > UpiValidator.MAX_AMOUNT_DECIMALS) {
            errors.add(label + " must have at most " + UpiValidator.MAX_AMOUNT_DECIMALS
                    + " decimal places");
        } else {
            return true;
        }
        return false;
    }

    static void throwIfAny(String heading, List<String> errors) {
        if (!errors.isEmpty()) {
            throw new QrIvoException(heading, errors);
        }
    }
}
