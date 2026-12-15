package io.github.tejes49.qrivo.sample;

import io.github.tejes49.qrivo.spring.QrIvoProperties;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Lists the payees for the dropdown. The page only gets IDs and names, and sends back an ID: the
 * UPI ID always stays a server-side decision.
 */
@RestController
class PayeeListController {

    record PayeeOption(String id, String name) {
    }

    private final QrIvoProperties properties;

    PayeeListController(QrIvoProperties properties) {
        this.properties = properties;
    }

    /** Empty when only one payee is configured: the page then shows no dropdown. */
    @GetMapping("/payees")
    List<PayeeOption> payees() {
        return properties.getPayees().entrySet().stream()
                .map(e -> new PayeeOption(e.getKey(), e.getValue().getName())).toList();
    }
}
