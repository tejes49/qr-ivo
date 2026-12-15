package io.github.tejes49.qrivo.spring;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import io.github.tejes49.qrivo.core.QrIvoException;
import io.github.tejes49.qrivo.core.UpiValidator;
import io.github.tejes49.qrivo.spring.web.QrIvoController;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.http.ResponseEntity;

/** {@code qr-ivo.limits.*} and the deprecated 0.1.0 properties it replaces. */
class QrIvoLimitsConfigTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(QrIvoAutoConfiguration.class));

    private final ApplicationContextRunner configured = runner.withPropertyValues(
            "qr-ivo.payee-vpa=shop@okaxis",
            "qr-ivo.payee-name=Tejes Store");

    private void assertLimits(UpiValidator.Limits expected, String... properties) {
        configured.withPropertyValues(properties).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(QrIvo.class).limits()).isEqualTo(expected);
        });
    }

    private static void assertFailure(ApplicationContextRunner runner, String message) {
        runner.run(context -> assertThat(context).getFailure().rootCause()
                .isInstanceOf(QrIvoException.class).hasMessage(message));
    }

    // ---------- Profiles and overrides ----------

    @Test
    void eachProfile() {
        assertLimits(UpiValidator.Limits.defaults());
        assertLimits(UpiValidator.Limits.defaults(), "qr-ivo.limits.profile=");
        assertLimits(UpiValidator.Limits.defaults(), "qr-ivo.limits.profile=default");
        assertLimits(UpiValidator.Limits.strict(), "qr-ivo.limits.profile=strict");
        assertLimits(UpiValidator.Limits.lenient(), "qr-ivo.limits.profile=lenient");
    }

    @Test
    void everyOverrideBeatsTheProfile() {
        assertLimits(new UpiValidator.Limits(new BigDecimal("500"), 11, 12, 13, 14, 15, 16),
                "qr-ivo.limits.profile=lenient",
                "qr-ivo.limits.max-amount=500",
                "qr-ivo.limits.note-max-length=11",
                "qr-ivo.limits.payee-name-max-length=12",
                "qr-ivo.limits.transaction-ref-max-length=13",
                "qr-ivo.limits.transaction-id-max-length=14",
                "qr-ivo.limits.reference-url-max-length=15",
                "qr-ivo.limits.merchant-id-max-length=16");
    }

    @Test
    void oldPropertiesStillWorkAndBeatTheProfile() {
        assertLimits(new UpiValidator.Limits(new BigDecimal("1000"), 20),
                "qr-ivo.max-amount=1000", "qr-ivo.note-max-length=20");
        // 50 is also the old default: setting it explicitly must still count
        assertLimits(UpiValidator.Limits.lenient().withNoteMaxLength(50),
                "qr-ivo.limits.profile=lenient", "qr-ivo.note-max-length=50");
    }

    @Test
    void newPropertiesBeatTheOldOnes() {
        assertLimits(new UpiValidator.Limits(new BigDecimal("2000"), 30),
                "qr-ivo.max-amount=1000", "qr-ivo.note-max-length=20",
                "qr-ivo.limits.max-amount=2000", "qr-ivo.limits.note-max-length=30");
    }

    @Test
    void payeeNameFromConfigUsesTheConfiguredLimit() {
        String name = "x".repeat(120);
        ApplicationContextRunner longName = runner.withPropertyValues(
                "qr-ivo.payee-vpa=shop@okaxis", "qr-ivo.payee-name=" + name);

        assertFailure(longName, "Invalid qr-ivo configuration: "
                + "qr-ivo.payee-name: Payee name is 120 chars; max is 99");
        longName.withPropertyValues("qr-ivo.limits.payee-name-max-length=120")
                .run(context -> assertThat(context.getBean(QrIvo.class).link(null, null))
                        .isEqualTo("upi://pay?pa=shop@okaxis&pn=" + name + "&cu=INR"));
    }

    // ---------- Bad config ----------

    @Test
    void badLimitsFailAtStartupAndNameTheProperty() {
        assertFailure(configured.withPropertyValues("qr-ivo.limits.max-amount=-1",
                        "qr-ivo.limits.note-max-length=0", "qr-ivo.limits.merchant-id-max-length=0"),
                "Invalid qr-ivo configuration (3 problems): "
                        + "qr-ivo.limits.max-amount: Max amount must be greater than 0, but was -1; "
                        + "qr-ivo.limits.note-max-length: Note max length must be at least 1, but was 0; "
                        + "qr-ivo.limits.merchant-id-max-length: "
                        + "Merchant ID max length must be at least 1, but was 0");
    }

    @Test
    void unknownProfileFailsAtStartup() {
        configured.withPropertyValues("qr-ivo.limits.profile=loose")
                .run(context -> assertThat(context).hasFailed());
    }

    // ---------- Protections no profile can turn off ----------

    @ParameterizedTest
    @ValueSource(strings = {"strict", "default", "lenient"})
    void amountCapsStayOnInEveryProfile(String profile) {
        new WebApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        QrIvoAutoConfiguration.class, QrIvoWebAutoConfiguration.class))
                .withPropertyValues("qr-ivo.payee-vpa=shop@okaxis", "qr-ivo.payee-name=Shop",
                        "qr-ivo.limits.profile=" + profile, "qr-ivo.limits.max-amount=1E+12")
                .run(context -> {
                    QrIvoController controller = context.getBean(QrIvoController.class);
                    assertThat(error(controller, "100000000"))
                            .isEqualTo("Amount 100000000 is too large; max is 99999999.99");
                    assertThat(error(controller, "0".repeat(20) + "1"))
                            .startsWith("Invalid amount: 21 characters is too long;");
                });
    }

    private static String error(QrIvoController controller, String amount) {
        try {
            ResponseEntity<byte[]> response = controller.link(amount, null, null);
            return "no error: " + response.getStatusCode();
        } catch (QrIvoException e) {
            return e.getMessage();
        }
    }

    // ---------- Links ----------

    @Test
    void version010ConfigGivesByteIdenticalLinks() {
        configured.withPropertyValues("qr-ivo.merchant-code=5411", "qr-ivo.max-amount=100000.00",
                "qr-ivo.note-max-length=60").run(context -> {
            QrIvo qrIvo = context.getBean(QrIvo.class);

            // Literal links in the 0.1.0 format.
            assertThat(qrIvo.link(new BigDecimal("499"), "Order 123")).isEqualTo(
                    "upi://pay?pa=shop@okaxis&pn=Tejes%20Store&mc=5411&tn=Order%20123&am=499.00&cu=INR");
            assertThat(qrIvo.link(qrIvo.payment().transactionRef("ORD123").note("A&B")
                    .amount(new BigDecimal("1E+3")).build())).isEqualTo("upi://pay?pa=shop@okaxis"
                    + "&pn=Tejes%20Store&mc=5411&tr=ORD123&tn=A%26B&am=1000.00&cu=INR");
        });
    }

    @Test
    void merchantParamsWorkThroughTheBean() {
        configured.run(context -> {
            QrIvo qrIvo = context.getBean(QrIvo.class);

            assertThat(qrIvo.link(qrIvo.payment().transactionRef("R1").mode("04").merchantId("M1").build()))
                    .isEqualTo("upi://pay?pa=shop@okaxis&pn=Tejes%20Store&tr=R1&cu=INR&mode=04&mid=M1");
        });
    }

    // ---------- IDE metadata ----------

    @Test
    void metadataListsTheNewPropertiesAndDeprecatesTheOldOnes() throws IOException {
        try (InputStream in = getClass().getResourceAsStream("/META-INF/spring-configuration-metadata.json")) {
            String json = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            for (String name : List.of("max-amount", "note-max-length")) {
                List<String> replacement = JsonPath.read(json,
                        "$.properties[?(@.name == 'qr-ivo." + name + "')].deprecation.replacement");
                assertThat(replacement).containsExactly("qr-ivo.limits." + name);
            }
            List<String> names = JsonPath.read(json, "$.properties[*].name");
            assertThat(names).contains("qr-ivo.limits.profile", "qr-ivo.limits.max-amount",
                    "qr-ivo.limits.note-max-length", "qr-ivo.limits.payee-name-max-length",
                    "qr-ivo.limits.transaction-ref-max-length", "qr-ivo.limits.transaction-id-max-length",
                    "qr-ivo.limits.reference-url-max-length", "qr-ivo.limits.merchant-id-max-length");
        }
    }
}
