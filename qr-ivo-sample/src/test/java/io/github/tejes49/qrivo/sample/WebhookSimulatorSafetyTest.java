package io.github.tejes49.qrivo.sample;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.tejes49.qrivo.payments.PaymentService;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

/** The simulator must be off unless asked for, and must stop the app anywhere but in development. */
class WebhookSimulatorSafetyTest {

    private static final String TEST_KEY = "rzp_test_FakeKeyForTests";
    private static final String ON = "--sample.webhook-simulator.enabled=true";

    private static ConfigurableApplicationContext start(String profiles, String keyId, String... more) {
        List<String> args = new ArrayList<>(List.of("--spring.profiles.active=" + profiles,
                "--qr-ivo.payee-vpa=demo@upi", "--qr-ivo.payee-name=Demo", "--RAZORPAY_KEY_ID=" + keyId,
                "--RAZORPAY_KEY_SECRET=fake-key-secret-1", "--RAZORPAY_WEBHOOK_SECRET=fake-webhook-secret-1"));
        args.addAll(List.of(more));
        return new SpringApplicationBuilder(QrIvoSampleApplication.class).web(WebApplicationType.NONE)
                .run(args.toArray(String[]::new));
    }

    @Test
    void offByDefaultEvenInDevelopment() {
        try (var context = start("checkout,dev", TEST_KEY)) {
            assertThat(context.getBeansOfType(CheckoutController.class)).hasSize(1);
            assertThat(context.getBeansOfType(WebhookSimulator.class)).isEmpty();
        }
    }

    @Test
    void thePlainSampleHasNoCheckoutAndNoPayments() {
        try (var context = start("", "")) {
            assertThat(context.getBeansOfType(PaymentService.class)).isEmpty();
            assertThat(context.getBeansOfType(CheckoutController.class)).isEmpty();
            assertThat(context.getBeansOfType(WebhookSimulator.class)).isEmpty();
        }
    }

    @Test
    void theCheckoutWithoutTheSimulatorMayUseLiveKeys() {
        try (var context = start("checkout,prod", "rzp_live_FakeKeyForTests")) {
            assertThat(context.getBeansOfType(WebhookSimulator.class)).isEmpty();
        }
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            checkout,dev,prod       | rzp_test_FakeKeyForTests | never run with a production profile
            checkout,dev,production | rzp_test_FakeKeyForTests | never run with a production profile
            checkout,dev,PROD       | rzp_test_FakeKeyForTests | never run with a production profile
            checkout,prod           | rzp_test_FakeKeyForTests | never run with a production profile
            prod                    | rzp_test_FakeKeyForTests | never run with a production profile
            checkout                | rzp_test_FakeKeyForTests | needs the profile 'dev'
            dev                     | rzp_test_FakeKeyForTests | needs the profile 'checkout'
            checkout,dev            | rzp_live_FakeKeyForTests | must start with rzp_test_
            """)
    void turnedOnInTheWrongPlaceItStopsTheApp(String profiles, String keyId, String problem) {
        assertThatThrownBy(() -> start(profiles, keyId, ON).close())
                .rootCause().isInstanceOf(IllegalStateException.class)
                .hasMessageStartingWith("sample.webhook-simulator.enabled is true")
                .hasMessageContaining(problem)
                .hasMessageNotContaining("FakeKeyForTests");
    }

    @Test
    void aMissingWebhookSecretStopsTheApp() {
        assertThatThrownBy(() -> start("checkout,dev", TEST_KEY, ON, "--qr-ivo.razorpay.webhook-secret=").close())
                .rootCause().hasMessageContaining("qr-ivo.razorpay.webhook-secret");
    }

    @Test
    void theCommittedConfigNeverTurnsItOnAndHoldsNoKeys() throws Exception {
        try (InputStream in = getClass().getResourceAsStream("/application.yml")) {
            String yml = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            List<String> settings = yml.lines().filter(line -> !line.strip().startsWith("#")).toList();
            assertThat(settings).noneMatch(line -> line.contains("simulator") || line.contains("rzp_"))
                    .contains("    key-id: ${RAZORPAY_KEY_ID:}", "    key-secret: ${RAZORPAY_KEY_SECRET:}",
                            "    webhook-secret: ${RAZORPAY_WEBHOOK_SECRET:}");
        }
    }
}
