package io.github.tejes49.qrivo.spring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.client.j2se.BufferedImageLuminanceSource;
import com.google.zxing.common.HybridBinarizer;
import com.jayway.jsonpath.JsonPath;
import io.github.tejes49.qrivo.core.QrIvoException;
import io.github.tejes49.qrivo.spring.web.QrIvoController;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.DispatcherServlet;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

/**
 * Uses plain {@code @EnableWebMvc} + {@link WebApplicationContextRunner} rather than Boot's
 * web test slices, so the same test compiles on Spring Boot 3 and 4.
 */
class QrIvoControllerTest {

    private static final String PAYEE = "pa=shop@okaxis&pn=Tejes%20Store";

    private final WebApplicationContextRunner runner = new WebApplicationContextRunner()
            .withUserConfiguration(MvcConfig.class)
            .withConfiguration(AutoConfigurations.of(QrIvoAutoConfiguration.class,
                    QrIvoWebAutoConfiguration.class))
            .withPropertyValues("qr-ivo.payee-vpa=shop@okaxis", "qr-ivo.payee-name=Tejes Store");

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    static class MvcConfig {
    }

    /** Some other controller in the user's app; our exception handler must not touch it. */
    @RestController
    static class OtherController {
        @GetMapping("/other/qrivo-error")
        String qrIvoError() {
            throw new QrIvoException("thrown by the user's own controller");
        }

        @GetMapping("/other/iae")
        String illegalArgument() {
            throw new IllegalArgumentException("plain IAE from the user's controller");
        }
    }

    private interface MvcTest {
        void run(MockMvc mvc) throws Exception;
    }

    private void withMvc(WebApplicationContextRunner r, MvcTest test) {
        r.run(context -> {
            assertThat(context).hasNotFailed();
            test.run(MockMvcBuilders.webAppContextSetup(context).build());
        });
    }

    private void withMvc(MvcTest test) {
        withMvc(runner, test);
    }

    private static String decode(byte[] png) throws Exception {
        BufferedImage image = ImageIO.read(new ByteArrayInputStream(png));
        return new MultiFormatReader().decode(
                new BinaryBitmap(new HybridBinarizer(new BufferedImageLuminanceSource(image))),
                Map.of(DecodeHintType.TRY_HARDER, Boolean.TRUE)).getText();
    }

    private static ResultActions expect400(ResultActions result) throws Exception {
        return result.andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith("application/json"))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"));
    }

    // ---------- /qr ----------

    @Nested
    class QrEndpoint {

        @Test
        void returnsPngThatScansBackToTheExpectedLink() {
            withMvc(mvc -> {
                byte[] png = mvc.perform(get("/qr-ivo/qr").param("amount", "499")
                                .param("note", "Order 123").param("ref", "ORD123"))
                        .andExpect(status().isOk())
                        .andExpect(content().contentType("image/png"))
                        .andReturn().getResponse().getContentAsByteArray();

                assertThat(decode(png)).isEqualTo(
                        "upi://pay?" + PAYEE + "&tr=ORD123&tn=Order%20123&am=499.00&cu=INR");
                assertThat(ImageIO.read(new ByteArrayInputStream(png)).getWidth()).isEqualTo(300);
            });
        }

        @Test
        void noParamsAtAllGivesOpenAmountQr() {
            withMvc(mvc -> {
                byte[] png = mvc.perform(get("/qr-ivo/qr")).andExpect(status().isOk())
                        .andReturn().getResponse().getContentAsByteArray();

                assertThat(decode(png)).isEqualTo("upi://pay?" + PAYEE + "&cu=INR");
            });
        }

        @Test
        void svgFormat() {
            withMvc(mvc -> {
                String svg = mvc.perform(get("/qr-ivo/qr").param("amount", "1").param("format", "svg"))
                        .andExpect(status().isOk())
                        .andExpect(content().contentType("image/svg+xml"))
                        .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

                assertThat(svg).startsWith("<svg").contains("width=\"300\"");
            });
        }

        @Test
        void formatIsCaseInsensitive() {
            withMvc(mvc -> mvc.perform(get("/qr-ivo/qr").param("format", "SVG"))
                    .andExpect(content().contentType("image/svg+xml")));
        }

        @Test
        void sizeParam() {
            withMvc(mvc -> {
                byte[] png = mvc.perform(get("/qr-ivo/qr").param("size", "500"))
                        .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();

                assertThat(ImageIO.read(new ByteArrayInputStream(png)).getWidth()).isEqualTo(500);
            });
        }

        @Test
        void sizeAboveMaxSizeIs400() {
            withMvc(mvc -> expect400(mvc.perform(get("/qr-ivo/qr").param("size", "5000")))
                    .andExpect(jsonPath("$.error").value("Size 5000 is too large; max is 1000")));
        }

        @Test
        void configuredMaxSizeIsUsed() {
            withMvc(runner.withPropertyValues("qr-ivo.web.max-size=400"), mvc -> {
                mvc.perform(get("/qr-ivo/qr").param("size", "400")).andExpect(status().isOk());
                expect400(mvc.perform(get("/qr-ivo/qr").param("size", "401")))
                        .andExpect(jsonPath("$.error").value("Size 401 is too large; max is 400"));
            });
        }

        @Test
        void sizeBelowMinimumIs400() {
            withMvc(mvc -> expect400(mvc.perform(get("/qr-ivo/qr").param("size", "50")))
                    .andExpect(jsonPath("$.error").value("QR size is 50 px; must be between 100 and 1000")));
        }

        @Test
        void nonNumericSizeIs400() {
            withMvc(mvc -> expect400(mvc.perform(get("/qr-ivo/qr").param("size", "big")))
                    .andExpect(jsonPath("$.error")
                            .value("Invalid size 'big': expected a whole number of pixels, e.g. 300")));
        }

        @Test
        void gifFormatIs400() {
            withMvc(mvc -> expect400(mvc.perform(get("/qr-ivo/qr").param("format", "gif")))
                    .andExpect(jsonPath("$.error").value("Invalid format 'gif': expected png or svg")));
        }

        @Test
        void codeTooBigForRequestedSizeIs400() {
            withMvc(mvc -> expect400(mvc.perform(get("/qr-ivo/qr").param("size", "100")
                            .param("note", "த".repeat(50))))
                    .andExpect(jsonPath("$.error").value(
                            org.hamcrest.Matchers.startsWith("This QR code needs at least"))));
        }
    }

    // ---------- /link ----------

    @Nested
    class LinkEndpoint {

        @Test
        void returnsTheRightJson() {
            withMvc(mvc -> mvc.perform(get("/qr-ivo/link").param("amount", "499")
                            .param("note", "Order 123").param("ref", "ORD123"))
                    .andExpect(status().isOk())
                    .andExpect(content().contentTypeCompatibleWith("application/json"))
                    .andExpect(content().json("{\"link\":\"upi://pay?" + PAYEE
                            + "&tr=ORD123&tn=Order%20123&am=499.00&cu=INR\"}", JsonCompareMode.STRICT)));
        }

        @Test
        void jsonIsValidUtf8EvenWithUnicodeNote() {
            withMvc(mvc -> {
                String body = mvc.perform(get("/qr-ivo/link").param("note", "தேஜஸ் கடை"))
                        .andExpect(status().isOk())
                        .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

                assertThat((String) JsonPath.read(body, "$.link")).contains(
                        "tn=%E0%AE%A4%E0%AF%87%E0%AE%9C%E0%AE%B8%E0%AF%8D%20%E0%AE%95%E0%AE%9F%E0%AF%88");
            });
        }
    }

    // ---------- bad amounts ----------

    @Nested
    class BadInput {

        @Test
        void amountAbc() {
            withMvc(mvc -> expect400(mvc.perform(get("/qr-ivo/qr").param("amount", "abc")))
                    .andExpect(jsonPath("$.error").value("Invalid amount 'abc': expected a number like 499 or 499.50"))
                    .andExpect(jsonPath("$.errors[0]").value("Invalid amount 'abc': expected a number like 499 or 499.50")));
        }

        @Test
        void amountMinus5() {
            withMvc(mvc -> expect400(mvc.perform(get("/qr-ivo/link").param("amount", "-5")))
                    .andExpect(jsonPath("$.error").value("Amount must be greater than 0, but was -5")));
        }

        @Test
        void amountWithThreeDecimals() {
            withMvc(mvc -> expect400(mvc.perform(get("/qr-ivo/link").param("amount", "10.999")))
                    .andExpect(jsonPath("$.error").value("Amount 10.999 has 3 decimal places; max is 2 (paise)")));
        }

        @Test
        void absurdAmountsAreRejectedNotComputed() {
            withMvc(mvc -> {
                expect400(mvc.perform(get("/qr-ivo/qr").param("amount", "1E+999999999")))
                        .andExpect(jsonPath("$.error").value("Amount 1E+999999999 is too large; max is 99999999.99"));
                expect400(mvc.perform(get("/qr-ivo/qr").param("amount", "1".repeat(5000))))
                        .andExpect(jsonPath("$.error").value(
                                "Invalid amount: 5000 characters is too long; expected a number like 499 or 499.50"));
            });
        }

        @Test
        void allProblemsReportedTogether() {
            withMvc(mvc -> expect400(mvc.perform(get("/qr-ivo/qr").param("amount", "abc")
                            .param("format", "gif").param("size", "5000").param("ref", "bad ref")))
                    .andExpect(jsonPath("$.errors.length()").value(4))
                    .andExpect(jsonPath("$.error").value(org.hamcrest.Matchers.startsWith(
                            "Invalid UPI payment (4 problems): "))));
        }

        @Test
        void userInputInErrorsIsSafelyEscaped() {
            withMvc(mvc -> {
                String body = expect400(mvc.perform(get("/qr-ivo/link").param("ref", "x\"<script>\\")))
                        .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

                assertThat(body).doesNotContain("<script>");
                assertThat((String) JsonPath.read(body, "$.error"))
                        .isEqualTo("Transaction ref 'x\"<script>\\' may only contain letters, digits, '-' and '_'");
            });
        }
    }

    // ---------- security ----------

    @Test
    void payeeFromRequestIsIgnored() {
        withMvc(mvc -> {
            String body = mvc.perform(get("/qr-ivo/link").param("amount", "10")
                            .param("pa", "scammer@ybl").param("pn", "Scammer")
                            .param("payeeVpa", "scammer@ybl").param("payee-vpa", "scammer@ybl"))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

            assertThat((String) JsonPath.read(body, "$.link"))
                    .isEqualTo("upi://pay?" + PAYEE + "&am=10.00&cu=INR")
                    .doesNotContain("scammer");

            byte[] png = mvc.perform(get("/qr-ivo/qr").param("pa", "scammer@ybl"))
                    .andReturn().getResponse().getContentAsByteArray();
            assertThat(decode(png)).doesNotContain("scammer").contains("pa=shop@okaxis");
        });
    }

    @Test
    void securityHeadersOnSuccess() {
        withMvc(mvc -> {
            for (String url : new String[] {"/qr-ivo/qr", "/qr-ivo/qr?format=svg", "/qr-ivo/link"}) {
                mvc.perform(get(url))
                        .andExpect(status().isOk())
                        .andExpect(header().string("Cache-Control", "no-store"))
                        .andExpect(header().string("X-Content-Type-Options", "nosniff"));
            }
        });
    }

    // ---------- configuration ----------

    @Test
    void customBasePath() {
        withMvc(runner.withPropertyValues("qr-ivo.web.base-path=/pay"), mvc -> {
            mvc.perform(get("/pay/qr")).andExpect(status().isOk())
                    .andExpect(content().contentType("image/png"));
            mvc.perform(get("/pay/link")).andExpect(status().isOk());
            mvc.perform(get("/qr-ivo/qr")).andExpect(status().isNotFound());
        });
    }

    @Test
    void disabledGives404() {
        runner.withPropertyValues("qr-ivo.web.enabled=false").run(context -> {
            assertThat(context).doesNotHaveBean(QrIvoController.class);
            assertThat(context).hasSingleBean(QrIvo.class);
            MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).build();
            mvc.perform(get("/qr-ivo/qr")).andExpect(status().isNotFound());
            mvc.perform(get("/qr-ivo/link")).andExpect(status().isNotFound());
        });
    }

    @Test
    void noPayeeConfiguredMeansNoEndpoints() {
        new WebApplicationContextRunner()
                .withUserConfiguration(MvcConfig.class)
                .withConfiguration(AutoConfigurations.of(QrIvoAutoConfiguration.class,
                        QrIvoWebAutoConfiguration.class))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean(QrIvoController.class);
                });
    }

    @Test
    void nonWebAppHasNoControllerButStillHasQrIvo() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(QrIvoAutoConfiguration.class,
                        QrIvoWebAutoConfiguration.class))
                .withPropertyValues("qr-ivo.payee-vpa=shop@okaxis", "qr-ivo.payee-name=Tejes Store")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(QrIvo.class);
                    assertThat(context).doesNotHaveBean(QrIvoController.class);
                });
    }

    @Test
    void webAppWithoutSpringMvcHasNoController() {
        runner.withClassLoader(new FilteredClassLoader(DispatcherServlet.class)).run(context -> {
            assertThat(context).hasSingleBean(QrIvo.class);
            assertThat(context).doesNotHaveBean(QrIvoController.class);
        });
    }

    @Test
    void userControllerMakesOursBackOff() {
        runner.withUserConfiguration(CustomControllerConfig.class).run(context -> {
            assertThat(context).hasSingleBean(QrIvoController.class);
            assertThat(context).doesNotHaveBean("qrIvoController");
        });
        withMvc(runner.withUserConfiguration(CustomControllerConfig.class), mvc -> {
            mvc.perform(get("/qr-ivo/qr")).andExpect(status().isNotFound());
            mvc.perform(get("/custom/qr")).andExpect(status().isOk());
        });
    }

    @Configuration(proxyBeanMethods = false)
    static class CustomControllerConfig {
        // Declared as the subclass: Spring MVC reads @RequestMapping from the bean's declared type.
        @Bean
        CustomPathController customController(QrIvo qrIvo) {
            return new CustomPathController(qrIvo);
        }
    }

    @org.springframework.web.bind.annotation.RequestMapping("/custom")
    static class CustomPathController extends QrIvoController {
        CustomPathController(QrIvo qrIvo) {
            super(qrIvo, 1000);
        }
    }

    @Test
    void invalidMaxSizeFailsAtStartup() {
        runner.withPropertyValues("qr-ivo.web.max-size=5000").run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).rootCause()
                    .isInstanceOf(QrIvoException.class)
                    .hasMessage("Invalid qr-ivo configuration: qr-ivo.web.max-size: 5000 must be between 100 and 1000");
        });
        runner.withPropertyValues("qr-ivo.web.max-size=200").run(context ->
                assertThat(context.getStartupFailure()).rootCause()
                        .hasMessageContaining("qr-ivo.web.max-size: 200 is smaller than qr-ivo.qr.size 300"));
    }

    // ---------- our handler is local to our controller ----------

    @Test
    void errorsFromOtherControllersAreNotHandledByUs() {
        withMvc(runner.withUserConfiguration(OtherController.class), mvc -> {
            assertThatThrownBy(() -> mvc.perform(get("/other/qrivo-error")))
                    .rootCause().isInstanceOf(QrIvoException.class)
                    .hasMessage("thrown by the user's own controller");
            assertThatThrownBy(() -> mvc.perform(get("/other/iae")))
                    .rootCause().isInstanceOf(IllegalArgumentException.class);

            // ...while our own endpoints still answer 400 JSON
            expect400(mvc.perform(get("/qr-ivo/link").param("amount", "abc")));
        });
    }

    @Test
    void controllerHasNoControllerAdvice() {
        assertThat(QrIvoController.class.isAnnotationPresent(
                org.springframework.web.bind.annotation.ControllerAdvice.class)).isFalse();
        assertThat(QrIvoController.class.isAnnotationPresent(
                org.springframework.web.bind.annotation.RestControllerAdvice.class)).isFalse();
    }
}
