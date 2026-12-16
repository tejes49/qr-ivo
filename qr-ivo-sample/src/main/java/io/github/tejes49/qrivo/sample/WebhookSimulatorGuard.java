package io.github.tejes49.qrivo.sample;

import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * Stops the app at startup if the {@link WebhookSimulator} is turned on anywhere but on a developer's
 * machine. It has no profile condition on purpose: it must also run in production.
 */
@Component
@ConditionalOnProperty(name = WebhookSimulator.ENABLED, havingValue = "true")
class WebhookSimulatorGuard {

    WebhookSimulatorGuard(Environment env) {
        List<String> profiles = List.of(env.getActiveProfiles());
        List<String> problems = new ArrayList<>();
        if (profiles.stream().anyMatch(p -> p.equalsIgnoreCase("prod") || p.equalsIgnoreCase("production"))) {
            problems.add("it must never run with a production profile");
        }
        if (!profiles.contains(WebhookSimulator.DEV)) {
            problems.add("it needs the profile 'dev'");
        }
        if (!profiles.contains(DemoShop.CHECKOUT)) {
            problems.add("it needs the profile 'checkout'");
        }
        // Only test keys, so live keys are refused, and so is anything unknown. Never print the key.
        if (!env.getProperty("qr-ivo.razorpay.key-id", "").startsWith("rzp_test_")) {
            problems.add("qr-ivo.razorpay.key-id (RAZORPAY_KEY_ID) must start with rzp_test_; a made-up one is enough");
        }
        if (!problems.isEmpty()) {
            throw new IllegalStateException(WebhookSimulator.ENABLED + " is true, but the webhook simulator is only"
                    + " for development: " + String.join("; ", problems));
        }
    }
}
