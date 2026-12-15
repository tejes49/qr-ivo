package io.github.tejes49.qrivo.spring;

import io.github.tejes49.qrivo.core.Payee;
import io.github.tejes49.qrivo.core.UpiValidator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Turns {@code qr-ivo.payee-*} and {@code qr-ivo.payees.*} into {@link Payee}s. Every problem is
 * reported with the full name of the property that caused it.
 *
 * <p>The top-level {@code merchant-code}, {@code mode} and {@code org-id} belong to the payee in
 * {@code qr-ivo.payee-vpa}. If that isn't set, they fill in whatever the default payee leaves out.
 * They never apply to any other payee.
 */
final class PayeeConfig {

    /** The ID of the payee configured with {@code qr-ivo.payee-vpa}. */
    static final String DEFAULT_ID = "default";

    private PayeeConfig() {
    }

    /** A configured value and the property it came from. */
    private record Setting(String property, String value) {

        boolean isSet() {
            return value != null && !value.isBlank();
        }

        Setting or(Setting fallback) {
            return !isSet() && fallback.isSet() ? fallback : this;
        }
    }

    /** The ID of the default payee, or {@code null} (with an error added) if it isn't clear. */
    static String defaultId(QrIvoProperties properties, List<String> errors) {
        String configured = properties.getDefaultPayee();
        if (configured != null && !configured.isBlank()) {
            return configured;
        }
        Map<String, ?> payees = properties.getPayees();
        if (hasTopLevelPayee(properties) || payees.containsKey(DEFAULT_ID)) {
            return DEFAULT_ID;
        }
        if (payees.size() == 1) {
            return payees.keySet().iterator().next();
        }
        errors.add(QrIvo.PREFIX + "default-payee: required when there are several payees; expected one of "
                + String.join(", ", payees.keySet()));
        return null;
    }

    static Map<String, Payee> read(QrIvoProperties properties, String defaultId,
            UpiValidator.Limits limits, boolean signed, List<String> errors) {
        Map<String, Payee> result = new LinkedHashMap<>();
        boolean topLevel = hasTopLevelPayee(properties);
        Setting none = new Setting("", null);
        Setting topCode = new Setting("merchant-code", properties.getMerchantCode());
        Setting topMode = new Setting("mode", properties.getMode());
        Setting topOrgId = new Setting("org-id", properties.getOrgId());

        if (topLevel) {
            Payee payee = payee(DEFAULT_ID, new Setting("payee-vpa", properties.getPayeeVpa()),
                    new Setting("payee-name", properties.getPayeeName()),
                    topCode, topMode, topOrgId, none, none, none, limits, signed, errors);
            result.put(DEFAULT_ID, payee);
        }
        properties.getPayees().forEach((id, config) -> {
            String path = "payees." + id;
            if (topLevel && id.equals(DEFAULT_ID)) {
                errors.add(QrIvo.PREFIX + path + ": qr-ivo.payee-vpa / payee-name already define the payee"
                        + " 'default'; use one or the other");
                return;
            }
            QrIvo.prefixed(errors, path, UpiValidator.payeeIdErrors(id));
            boolean inherits = !topLevel && id.equals(defaultId);
            Setting code = new Setting(path + ".merchant-code", config.getMerchantCode());
            Setting mode = new Setting(path + ".mode", config.getMode());
            Setting orgId = new Setting(path + ".org-id", config.getOrgId());
            result.put(id, payee(id, new Setting(path + ".vpa", config.getVpa()),
                    new Setting(path + ".name", config.getName()),
                    inherits ? code.or(topCode) : code,
                    inherits ? mode.or(topMode) : mode,
                    inherits ? orgId.or(topOrgId) : orgId,
                    new Setting(path + ".merchant-id", config.getMerchantId()),
                    new Setting(path + ".store-id", config.getStoreId()),
                    new Setting(path + ".terminal-id", config.getTerminalId()),
                    limits, signed, errors));
        });
        return result;
    }

    /**
     * Reports top-level values that would be ignored because the default payee comes from the app's
     * own registry.
     */
    static void rejectUnusedTopLevel(QrIvoProperties properties, List<String> errors) {
        if (hasTopLevelPayee(properties)) {
            return; // they belong to the payee in qr-ivo.payee-vpa
        }
        for (Setting setting : List.of(new Setting("merchant-code", properties.getMerchantCode()),
                new Setting("mode", properties.getMode()), new Setting("org-id", properties.getOrgId()))) {
            if (setting.isSet()) {
                errors.add(QrIvo.PREFIX + setting.property() + ": has no effect, because the default payee '"
                        + properties.getDefaultPayee() + "' comes from your PayeeRegistry; set it on that payee");
            }
        }
    }

    private static boolean hasTopLevelPayee(QrIvoProperties properties) {
        boolean nothingElse = properties.getPayees().isEmpty()
                && (properties.getDefaultPayee() == null || properties.getDefaultPayee().isBlank());
        return properties.getPayeeVpa() != null || properties.getPayeeName() != null || nothingElse;
    }

    /** Returns the payee, or {@code null} if errors were added. */
    private static Payee payee(String id, Setting vpa, Setting name, Setting merchantCode, Setting mode,
            Setting orgId, Setting merchantId, Setting storeId, Setting terminalId,
            UpiValidator.Limits limits, boolean signed, List<String> errors) {
        int before = errors.size();
        QrIvo.prefixed(errors, vpa.property(), UpiValidator.payeeVpaErrors(vpa.value()));
        QrIvo.prefixed(errors, name.property(), UpiValidator.payeeNameErrors(name.value(), limits));
        QrIvo.prefixed(errors, merchantCode.property(), UpiValidator.merchantCodeErrors(merchantCode.value()));
        QrIvo.prefixed(errors, mode.property(), UpiValidator.modeErrors(mode.value()));
        QrIvo.prefixed(errors, orgId.property(), UpiValidator.orgIdErrors(orgId.value()));
        QrIvo.prefixed(errors, merchantId.property(), UpiValidator.merchantIdErrors(merchantId.value(), limits));
        QrIvo.prefixed(errors, storeId.property(), UpiValidator.storeIdErrors(storeId.value(), limits));
        QrIvo.prefixed(errors, terminalId.property(), UpiValidator.terminalIdErrors(terminalId.value(), limits));
        if (signed) {
            requireForSigning(mode, "a 2-digit mode, e.g. 05", errors);
            requireForSigning(orgId, "your 6-digit organisation ID", errors);
        }
        if (errors.size() > before || !UpiValidator.payeeIdErrors(id).isEmpty()) {
            return null;
        }
        return new Payee(id, vpa.value(), name.value(), merchantCode.value(), mode.value(), orgId.value(),
                merchantId.value(), storeId.value(), terminalId.value());
    }

    private static void requireForSigning(Setting setting, String expected, List<String> errors) {
        if (!setting.isSet()) {
            errors.add(QrIvo.PREFIX + setting.property() + ": required because links are signed; expected "
                    + expected);
        }
    }
}
