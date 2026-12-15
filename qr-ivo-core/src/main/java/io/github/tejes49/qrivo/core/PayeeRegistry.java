package io.github.tejes49.qrivo.core;

import java.util.Optional;

/**
 * Looks up payees by your own ID. Implement it to load payees from somewhere other than
 * configuration, e.g. sellers from your database.
 *
 * <p>The ID may come straight from a web request, so treat it as untrusted: look it up, never build
 * a payee from it, and return only payees who are currently allowed to receive money.
 * Implementations must be thread-safe.
 */
@FunctionalInterface
public interface PayeeRegistry {

    /**
     * Finds a payee.
     *
     * @param id the payee's ID; never {@code null} or blank
     * @return the payee, or empty if there is none with that ID
     */
    Optional<Payee> find(String id);
}
