package io.github.tejes49.qrivo.spring;

import io.github.tejes49.qrivo.core.Payee;
import io.github.tejes49.qrivo.core.PayeeRegistry;
import io.github.tejes49.qrivo.core.QrIvoException;
import io.github.tejes49.qrivo.core.UpiValidator;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The built-in {@link PayeeRegistry}: payees from {@code qr-ivo.payees.*}, plus the one from
 * {@code qr-ivo.payee-vpa} with the ID {@code default}.
 *
 * <p>Define your own {@link PayeeRegistry} bean to replace it. To combine both, create one of these
 * inside yours and ask it first.
 */
public final class ConfigPayeeRegistry implements PayeeRegistry {

    private final Map<String, Payee> payees;

    /**
     * Reads the payees from configuration, validating every value.
     *
     * @param properties the bound {@code qr-ivo.*} properties
     * @throws QrIvoException listing every invalid property, by name
     */
    public ConfigPayeeRegistry(QrIvoProperties properties) {
        List<String> errors = new ArrayList<>();
        UpiValidator.Limits limits = QrIvo.resolveLimits(properties, errors);
        String defaultId = PayeeConfig.defaultId(properties, errors);
        Map<String, Payee> read = PayeeConfig.read(properties, defaultId, limits, false, errors);
        if (!errors.isEmpty()) {
            throw new QrIvoException("Invalid qr-ivo configuration", errors);
        }
        this.payees = Map.copyOf(read);
    }

    /** For payees that were already validated. */
    ConfigPayeeRegistry(Map<String, Payee> payees) {
        this.payees = Map.copyOf(payees);
    }

    @Override
    public Optional<Payee> find(String id) {
        return Optional.ofNullable(payees.get(id));
    }
}
