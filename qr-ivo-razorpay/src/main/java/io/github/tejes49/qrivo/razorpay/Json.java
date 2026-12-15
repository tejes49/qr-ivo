package io.github.tejes49.qrivo.razorpay;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

/** Reads the few JSON fields that are needed, with clear errors if one is missing. */
final class Json {

    private Json() {
    }

    static JsonObject parse(String text) {
        try {
            JsonElement root = JsonParser.parseString(text);
            if (root.isJsonObject()) {
                return root.getAsJsonObject();
            }
        } catch (JsonParseException e) {
            // Without the cause: its message can quote the text.
        }
        throw new RazorpayException("Razorpay sent something that is not a JSON object", null);
    }

    /** {@code null} if missing or not an object. Razorpay writes empty notes as an array. */
    static JsonObject object(JsonObject from, String name) {
        JsonElement value = from == null ? null : from.get(name);
        return value != null && value.isJsonObject() ? value.getAsJsonObject() : null;
    }

    /** {@code null} if missing or not a text. */
    static String text(JsonObject from, String name) {
        JsonElement value = from == null ? null : from.get(name);
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()
                ? value.getAsString() : null;
    }

    /** {@code null} if missing or {@code null}. */
    static Long number(JsonObject from, String name) {
        JsonElement value = from == null ? null : from.get(name);
        if (value == null || value.isJsonNull()) {
            return null;
        }
        try {
            return value.getAsBigDecimal().longValueExact();
        } catch (RuntimeException e) {
            throw new RazorpayException("Razorpay sent a '" + name + "' that is not a whole number", null);
        }
    }

    static RazorpayPayment payment(JsonObject from) {
        String id = text(from, "id");
        Long amount = number(from, "amount");
        if (id == null || amount == null) {
            throw new RazorpayException("Razorpay sent a payment without an id or amount", null);
        }
        return new RazorpayPayment(id, Paise.toRupees(amount), text(from, "currency"), text(from, "status"));
    }
}
