package io.github.tejes49.qrivo.spring.payments;

import io.github.tejes49.qrivo.payments.InMemoryPaymentStore;
import io.github.tejes49.qrivo.payments.PaymentStore;

/** The in-memory store against the shared contract. */
class InMemoryPaymentStoreContractTest extends PaymentStoreContract {

    @Override
    PaymentStore newStore() {
        return new InMemoryPaymentStore();
    }
}
