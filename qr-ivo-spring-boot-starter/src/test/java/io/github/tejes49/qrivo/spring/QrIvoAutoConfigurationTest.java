package io.github.tejes49.qrivo.spring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jayway.jsonpath.JsonPath;
import io.github.tejes49.qrivo.core.QrIvoException;
import io.github.tejes49.qrivo.core.QrOptions;
import io.github.tejes49.qrivo.core.UpiLinkBuilder;
import io.github.tejes49.qrivo.core.UpiPayment;
import io.github.tejes49.qrivo.core.UpiQrGenerator;
import io.github.tejes49.qrivo.core.UpiValidator;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.assertj.AssertableApplicationContext;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

class QrIvoAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(QrIvoAutoConfiguration.class));

    private final ApplicationContextRunner configured = runner.withPropertyValues(
            "qr-ivo.payee-vpa=shop@okaxis",
            "qr-ivo.payee-name=Tejes Store");

    private static String failureMessage(AssertableApplicationContext context) {
        assertThat(context).hasFailed();
        Throwable root = context.getStartupFailure();
        while (root.getCause() != null) {
            root = root.getCause();
        }
        assertThat(root).isInstanceOf(QrIvoException.class);
        return root.getMessage();
    }

    // ---------- Conditions ----------

    @Test
    void noPayeeVpaMeansNoBean() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(QrIvo.class);
            assertThat(context).doesNotHaveBean(QrIvoProperties.class);
        });
    }

    @Test
    void otherQrIvoPropertiesWithoutPayeeVpaStillMeanNoBean() {
        runner.withPropertyValues("qr-ivo.payee-name=Shop", "qr-ivo.qr.size=50")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean(QrIvo.class);
                });
    }

    @Test
    void userDefinedBeanMakesOursBackOff() {
        configured.withUserConfiguration(CustomQrIvoConfig.class).run(context -> {
            assertThat(context).hasSingleBean(QrIvo.class);
            assertThat(context.getBean(QrIvo.class)).isSameAs(CustomQrIvoConfig.CUSTOM);
            assertThat(context).doesNotHaveBean("qrIvo");
        });
    }

    @Configuration(proxyBeanMethods = false)
    static class CustomQrIvoConfig {
        static final QrIvo CUSTOM;

        static {
            QrIvoProperties p = new QrIvoProperties();
            p.setPayeeVpa("custom@ybl");
            p.setPayeeName("Custom");
            CUSTOM = new QrIvo(p);
        }

        @Bean
        QrIvo myQrIvo() {
            return CUSTOM;
        }
    }

    @Test
    void registeredInAutoConfigurationImports() throws IOException {
        try (InputStream in = getClass().getResourceAsStream(
                "/META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports")) {
            assertThat(in).isNotNull();
            assertThat(new String(in.readAllBytes(), StandardCharsets.UTF_8).lines())
                    .contains(QrIvoAutoConfiguration.class.getName());
        }
    }

    // ---------- Valid config ----------

    @Nested
    class ValidConfig {

        @Test
        void beanExistsAndLinkMatchesCore() {
            configured.run(context -> {
                assertThat(context).hasSingleBean(QrIvo.class);
                QrIvo qrIvo = context.getBean(QrIvo.class);

                String expected = UpiLinkBuilder.build(UpiPayment.builder()
                        .payeeVpa("shop@okaxis").payeeName("Tejes Store")
                        .amount(new BigDecimal("499")).note("Order 123").build());

                assertThat(qrIvo.link(new BigDecimal("499"), "Order 123")).isEqualTo(expected)
                        .isEqualTo("upi://pay?pa=shop@okaxis&pn=Tejes%20Store&tn=Order%20123&am=499.00&cu=INR");
            });
        }

        @Test
        void noAmountLetsCustomerTypeIt() {
            configured.run(context -> assertThat(context.getBean(QrIvo.class).link(null, "Donation"))
                    .isEqualTo("upi://pay?pa=shop@okaxis&pn=Tejes%20Store&tn=Donation&cu=INR"));
        }

        @Test
        void paymentBuilderIsPrefilledWithPayeeAndMerchantCode() {
            configured.withPropertyValues("qr-ivo.merchant-code=5411").run(context -> {
                QrIvo qrIvo = context.getBean(QrIvo.class);
                UpiPayment p = qrIvo.payment().amount(new BigDecimal("499")).transactionRef("ORD123").build();

                assertThat(p.payeeVpa()).isEqualTo("shop@okaxis");
                assertThat(p.payeeName()).isEqualTo("Tejes Store");
                assertThat(p.merchantCode()).isEqualTo("5411");
                assertThat(qrIvo.link(p)).isEqualTo(
                        "upi://pay?pa=shop@okaxis&pn=Tejes%20Store&mc=5411&tr=ORD123&am=499.00&cu=INR");
            });
        }

        @Test
        void qrPngAndSvgMatchCoreWithDefaultOptions() {
            configured.run(context -> {
                QrIvo qrIvo = context.getBean(QrIvo.class);
                String link = qrIvo.link(BigDecimal.TEN, "Tea");

                assertThat(qrIvo.qrOptions()).isEqualTo(QrOptions.defaults());
                assertThat(qrIvo.qrPng(BigDecimal.TEN, "Tea"))
                        .isEqualTo(UpiQrGenerator.png(link, QrOptions.defaults()));
                assertThat(qrIvo.qrSvg(BigDecimal.TEN, "Tea"))
                        .isEqualTo(UpiQrGenerator.svg(link, QrOptions.defaults()));
            });
        }

        @Test
        void qrOptionsComeFromConfig() {
            configured.withPropertyValues("qr-ivo.qr.size=500", "qr-ivo.qr.margin=4",
                    "qr-ivo.qr.error-correction=h").run(context -> {
                QrIvo qrIvo = context.getBean(QrIvo.class);
                QrOptions expected = new QrOptions(500, 4, QrOptions.ErrorCorrection.H);

                assertThat(qrIvo.qrOptions()).isEqualTo(expected);
                byte[] png = qrIvo.qrPng(BigDecimal.ONE, null);
                assertThat(ImageIO.read(new ByteArrayInputStream(png)).getWidth()).isEqualTo(500);
                assertThat(png).isEqualTo(UpiQrGenerator.png(qrIvo.link(BigDecimal.ONE, null), expected));
                assertThat(qrIvo.qrSvg(BigDecimal.ONE, null)).contains("width=\"500\"");
            });
        }

        @Test
        void propertiesAreBoundIncludingWebSettings() {
            configured.withPropertyValues("qr-ivo.web.enabled=false", "qr-ivo.web.base-path=/pay",
                    "qr-ivo.web.max-size=800").run(context -> {
                QrIvoProperties p = context.getBean(QrIvoProperties.class);
                assertThat(p.getWeb().isEnabled()).isFalse();
                assertThat(p.getWeb().getBasePath()).isEqualTo("/pay");
                assertThat(p.getWeb().getMaxSize()).isEqualTo(800);
            });
        }

        @Test
        void defaultsMatchCoreConstants() {
            QrIvoProperties p = new QrIvoProperties();
            assertThat(p.getNoteMaxLength()).isEqualTo(UpiValidator.DEFAULT_NOTE_MAX_LENGTH);
            assertThat(p.getQr().getSize()).isEqualTo(QrOptions.DEFAULT_SIZE);
            assertThat(p.getQr().getMargin()).isEqualTo(QrOptions.DEFAULT_MARGIN);
            assertThat(p.getQr().getErrorCorrection()).isEqualTo(QrOptions.defaults().errorCorrection());
            assertThat(p.getMaxAmount()).isNull();
            assertThat(p.getWeb().isEnabled()).isTrue();
            assertThat(p.getWeb().getBasePath()).isEqualTo("/qr-ivo");
            assertThat(p.getWeb().getMaxSize()).isEqualTo(QrOptions.MAX_SIZE);
        }
    }

    // ---------- Invalid config fails at startup ----------

    @Nested
    class InvalidConfig {

        @Test
        void invalidVpa() {
            runner.withPropertyValues("qr-ivo.payee-vpa=shop@", "qr-ivo.payee-name=Shop").run(context ->
                    assertThat(failureMessage(context)).isEqualTo("Invalid qr-ivo configuration: "
                            + "qr-ivo.payee-vpa: Invalid UPI ID 'shop@': expected format name@bank"));
        }

        @Test
        void emptyVpa() {
            runner.withPropertyValues("qr-ivo.payee-vpa=", "qr-ivo.payee-name=Shop").run(context ->
                    assertThat(failureMessage(context))
                            .contains("qr-ivo.payee-vpa: Payee UPI ID must not be blank"));
        }

        @Test
        void missingPayeeName() {
            runner.withPropertyValues("qr-ivo.payee-vpa=shop@okaxis").run(context ->
                    assertThat(failureMessage(context)).isEqualTo("Invalid qr-ivo configuration: "
                            + "qr-ivo.payee-name: Payee name must not be blank"));
        }

        @Test
        void qrSizeTooSmall() {
            configured.withPropertyValues("qr-ivo.qr.size=50").run(context ->
                    assertThat(failureMessage(context)).isEqualTo("Invalid qr-ivo configuration: "
                            + "qr-ivo.qr.size: QR size is 50 px; must be between 100 and 1000"));
        }

        @Test
        void badMerchantCode() {
            configured.withPropertyValues("qr-ivo.merchant-code=54").run(context ->
                    assertThat(failureMessage(context))
                            .contains("qr-ivo.merchant-code: Merchant code '54' must be exactly 4 digits"));
        }

        @Test
        void badLimitsAndMargin() {
            configured.withPropertyValues("qr-ivo.max-amount=0", "qr-ivo.note-max-length=0",
                    "qr-ivo.qr.margin=50").run(context -> {
                String message = failureMessage(context);
                assertThat(message)
                        .contains("qr-ivo.max-amount: Max amount must be greater than 0, but was 0")
                        .contains("qr-ivo.note-max-length: Note max length must be at least 1, but was 0")
                        .contains("qr-ivo.qr.margin: QR margin is 50; must be between 0 and 20");
            });
        }

        @Test
        void allProblemsAreReportedTogether() {
            runner.withPropertyValues("qr-ivo.payee-vpa=bad", "qr-ivo.merchant-code=x",
                    "qr-ivo.qr.size=5000").run(context -> {
                QrIvoException e = (QrIvoException) rootCause(context.getStartupFailure());
                assertThat(e.getErrors()).containsExactly(
                        "qr-ivo.payee-vpa: Invalid UPI ID 'bad': expected format name@bank",
                        "qr-ivo.payee-name: Payee name must not be blank",
                        "qr-ivo.merchant-code: Merchant code 'x' must be exactly 4 digits, e.g. 5411",
                        "qr-ivo.qr.size: QR size is 5000 px; must be between 100 and 1000");
                assertThat(e.getMessage()).startsWith("Invalid qr-ivo configuration (4 problems): ");
            });
        }

        private Throwable rootCause(Throwable t) {
            while (t.getCause() != null) {
                t = t.getCause();
            }
            return t;
        }
    }

    // ---------- Limits from config are enforced ----------

    @Nested
    class Limits {

        @Test
        void maxAmountIsEnforced() {
            configured.withPropertyValues("qr-ivo.max-amount=1000.00").run(context -> {
                QrIvo qrIvo = context.getBean(QrIvo.class);

                assertThat(qrIvo.link(new BigDecimal("1000"), null)).contains("am=1000.00");
                assertThatThrownBy(() -> qrIvo.link(new BigDecimal("1000.01"), null))
                        .isInstanceOf(QrIvoException.class)
                        .hasMessage("Amount 1000.01 is more than the maximum allowed 1000.00");
                assertThatThrownBy(() -> qrIvo.qrPng(new BigDecimal("5000"), null))
                        .isInstanceOf(QrIvoException.class);
                assertThatThrownBy(() -> qrIvo.qrSvg(new BigDecimal("5000"), null))
                        .isInstanceOf(QrIvoException.class);
                assertThatThrownBy(() -> qrIvo.payment().amount(new BigDecimal("5000")).build())
                        .isInstanceOf(QrIvoException.class);
            });
        }

        @Test
        void maxAmountIsEnforcedEvenForPaymentsBuiltElsewhere() {
            configured.withPropertyValues("qr-ivo.max-amount=100").run(context -> {
                QrIvo qrIvo = context.getBean(QrIvo.class);
                UpiPayment big = UpiPayment.builder().payeeVpa("shop@okaxis").payeeName("Shop")
                        .amount(new BigDecimal("500")).build(); // no limits applied here

                assertThatThrownBy(() -> qrIvo.link(big)).isInstanceOf(QrIvoException.class);
                assertThatThrownBy(() -> qrIvo.qrPng(big)).isInstanceOf(QrIvoException.class);
                assertThatThrownBy(() -> qrIvo.qrSvg(big)).isInstanceOf(QrIvoException.class);
            });
        }

        @Test
        void noMaxAmountByDefault() {
            configured.run(context -> assertThat(context.getBean(QrIvo.class)
                    .link(new BigDecimal("99999999"), null)).contains("am=99999999.00"));
        }

        @Test
        void noteMaxLengthIsEnforced() {
            configured.withPropertyValues("qr-ivo.note-max-length=20").run(context -> {
                QrIvo qrIvo = context.getBean(QrIvo.class);

                assertThat(qrIvo.link(null, "n".repeat(20))).contains("tn=" + "n".repeat(20));
                assertThatThrownBy(() -> qrIvo.link(null, "n".repeat(21)))
                        .isInstanceOf(QrIvoException.class)
                        .hasMessage("Note is 21 chars; max is 20");
            });
        }

        @Test
        void noteMaxLengthCanBeRaised() {
            configured.withPropertyValues("qr-ivo.note-max-length=80").run(context ->
                    assertThat(context.getBean(QrIvo.class).link(null, "n".repeat(72))).isNotNull());
        }

        @Test
        void defaultNoteMaxLengthIs50() {
            configured.run(context -> assertThatThrownBy(
                    () -> context.getBean(QrIvo.class).link(null, "n".repeat(51)))
                    .hasMessage("Note is 51 chars; max is 50"));
        }
    }

    // ---------- IDE auto-complete metadata ----------

    @Test
    void configurationMetadataIsGenerated() throws IOException {
        try (InputStream in = getClass().getResourceAsStream("/META-INF/spring-configuration-metadata.json")) {
            assertThat(in).as("spring-configuration-metadata.json on classpath").isNotNull();
            String json = new String(in.readAllBytes(), StandardCharsets.UTF_8);

            List<String> names = JsonPath.read(json, "$.properties[*].name");
            assertThat(names).contains(
                    "qr-ivo.payee-vpa", "qr-ivo.payee-name", "qr-ivo.merchant-code",
                    "qr-ivo.max-amount", "qr-ivo.note-max-length",
                    "qr-ivo.qr.size", "qr-ivo.qr.margin", "qr-ivo.qr.error-correction",
                    "qr-ivo.web.enabled", "qr-ivo.web.base-path", "qr-ivo.web.max-size",
                    "qr-ivo.web.direct-links.enabled");

            List<Map<String, Object>> payeeVpa =
                    JsonPath.read(json, "$.properties[?(@.name == 'qr-ivo.payee-vpa')]");
            assertThat((String) payeeVpa.get(0).get("description")).startsWith("Payee UPI ID");
            List<Object> sizeDefault =
                    JsonPath.read(json, "$.properties[?(@.name == 'qr-ivo.qr.size')].defaultValue");
            assertThat(sizeDefault).containsExactly(300);
        }
    }
}
