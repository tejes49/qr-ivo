package io.github.tejes49.qrivo.spring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.tejes49.qrivo.core.Payee;
import io.github.tejes49.qrivo.core.PayeeRegistry;
import io.github.tejes49.qrivo.core.QrIvoException;
import io.github.tejes49.qrivo.core.QrOptions;
import io.github.tejes49.qrivo.core.UpiLinkSigner;
import io.github.tejes49.qrivo.core.UpiQrGenerator;
import java.math.BigDecimal;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

/** Several payees: {@code qr-ivo.payees.*}, custom registries and the {@code payee} parameter. */
class QrIvoPayeesTest {

    private static final String[] TWO_PAYEES = {
            "qr-ivo.default-payee=buildkart",
            "qr-ivo.payees.buildkart.vpa=buildkart@okaxis",
            "qr-ivo.payees.buildkart.name=BuildKart",
            "qr-ivo.payees.buildkart.merchant-code=5211",
            "qr-ivo.payees.painter-ravi.vpa=ravi@ybl",
            "qr-ivo.payees.painter-ravi.name=Ravi Painting Works"};

    private static final String BUILDKART =
            "upi://pay?pa=buildkart@okaxis&pn=BuildKart&mc=5211&tn=Order%20123&am=499.00&cu=INR";
    private static final String RAVI =
            "upi://pay?pa=ravi@ybl&pn=Ravi%20Painting%20Works&tn=Order%20123&am=499.00&cu=INR";

    private final ApplicationContextRunner empty = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(QrIvoAutoConfiguration.class));

    private final ApplicationContextRunner twoPayees = empty.withPropertyValues(TWO_PAYEES);

    private static String link(QrIvo qrIvo) {
        return qrIvo.link(new BigDecimal("499"), "Order 123");
    }

    private static void assertConfigError(ApplicationContextRunner runner, String message) {
        runner.run(context -> assertThat(context).getFailure().rootCause()
                .isInstanceOf(QrIvoException.class).hasMessage("Invalid qr-ivo configuration" + message));
    }

    private static PayeeRegistry registryOf(Payee... payees) {
        Map<String, Payee> byId = new ConcurrentHashMap<>();
        for (Payee payee : payees) {
            byId.put(payee.id(), payee);
        }
        return id -> Optional.ofNullable(byId.get(id));
    }

    private static Payee seller(String id) {
        return Payee.builder(id).vpa(id + "@upi").name("Seller").build();
    }

    // ---------- Payees from config ----------

    @Nested
    class FromConfig {

        @Test
        void twoPayeesGiveTwoDifferentLinks() {
            twoPayees.run(context -> {
                QrIvo qrIvo = context.getBean(QrIvo.class);

                assertThat(link(qrIvo.forPayee("buildkart"))).isEqualTo(BUILDKART);
                assertThat(link(qrIvo.forPayee("painter-ravi"))).isEqualTo(RAVI);
                assertThat(link(qrIvo)).as("default payee").isEqualTo(BUILDKART);
                assertThat(link(qrIvo.forPayee("painter-ravi").forPayee("buildkart"))).isEqualTo(BUILDKART);
            });
        }

        @Test
        void qrCodesAreForThatPayeeToo() {
            twoPayees.run(context -> {
                QrIvo ravi = context.getBean(QrIvo.class).forPayee("painter-ravi");

                assertThat(ravi.qrPng(new BigDecimal("499"), "Order 123"))
                        .isEqualTo(UpiQrGenerator.png(RAVI, ravi.qrOptions()));
                assertThat(ravi.qrSvg(new BigDecimal("499"), "Order 123"))
                        .isEqualTo(UpiQrGenerator.svg(RAVI, ravi.qrOptions()));
            });
        }

        @Test
        void everyPerPayeeSettingIsUsed() {
            twoPayees.withPropertyValues("qr-ivo.payees.painter-ravi.merchant-code=1111",
                    "qr-ivo.payees.painter-ravi.mode=01", "qr-ivo.payees.painter-ravi.org-id=222222",
                    "qr-ivo.payees.painter-ravi.merchant-id=M3", "qr-ivo.payees.painter-ravi.store-id=S4",
                    "qr-ivo.payees.painter-ravi.terminal-id=T5").run(context -> {
                QrIvo qrIvo = context.getBean(QrIvo.class);
                QrIvo ravi = qrIvo.forPayee("painter-ravi");

                assertThat(ravi.link(ravi.payment().transactionRef("R1").build())).isEqualTo(
                        "upi://pay?pa=ravi@ybl&pn=Ravi%20Painting%20Works&mc=1111&tr=R1&cu=INR"
                                + "&mode=01&orgid=222222&mid=M3&msid=S4&mtid=T5");
                assertThat(link(qrIvo)).as("the other payee is unaffected").isEqualTo(BUILDKART);
            });
        }

        @Test
        void limitsApplyToEveryPayee() {
            twoPayees.withPropertyValues("qr-ivo.limits.max-amount=100").run(context ->
                    assertThatThrownBy(() -> link(context.getBean(QrIvo.class).forPayee("painter-ravi")))
                            .hasMessage("Amount 499 is more than the maximum allowed 100"));
        }

        @Test
        void unknownPayee() {
            twoPayees.run(context -> {
                QrIvo qrIvo = context.getBean(QrIvo.class);

                for (String id : new String[] {"x", "", "BuildKart", "ravi@ybl", null}) {
                    assertThatThrownBy(() -> qrIvo.forPayee(id)).isInstanceOf(QrIvoException.class)
                            .hasMessage("Unknown payee '" + id + "'");
                    assertThat(qrIvo.findPayee(id)).isEmpty();
                }
            });
        }
    }

    // ---------- Which payee is the default ----------

    @Nested
    class DefaultPayee {

        @Test
        void version010ConfigBecomesThePayeeNamedDefault() {
            empty.withPropertyValues("qr-ivo.payee-vpa=shop@okaxis", "qr-ivo.payee-name=Shop").run(context -> {
                QrIvo qrIvo = context.getBean(QrIvo.class);
                assertThat(link(qrIvo))
                        .isEqualTo("upi://pay?pa=shop@okaxis&pn=Shop&tn=Order%20123&am=499.00&cu=INR")
                        .isEqualTo(link(qrIvo.forPayee("default")));
            });
        }

        @Test
        void oldAndNewConfigWorkTogether() {
            ApplicationContextRunner both = empty.withPropertyValues(
                    "qr-ivo.payee-vpa=shop@okaxis", "qr-ivo.payee-name=Shop", "qr-ivo.merchant-code=5411",
                    "qr-ivo.payees.painter-ravi.vpa=ravi@ybl",
                    "qr-ivo.payees.painter-ravi.name=Ravi Painting Works");

            both.run(context -> {
                QrIvo qrIvo = context.getBean(QrIvo.class);
                assertThat(link(qrIvo)).contains("pa=shop@okaxis", "mc=5411");
                assertThat(link(qrIvo.forPayee("painter-ravi"))).as("doesn't inherit mc").isEqualTo(RAVI);
            });
            both.withPropertyValues("qr-ivo.default-payee=painter-ravi").run(context -> {
                QrIvo qrIvo = context.getBean(QrIvo.class);
                assertThat(link(qrIvo)).as("mc belongs to payee-vpa").isEqualTo(RAVI);
                assertThat(link(qrIvo.forPayee("default"))).contains("pa=shop@okaxis", "mc=5411");
            });
        }

        @Test
        void aSinglePayeeOrOneNamedDefaultNeedsNoDefaultPayeeSetting() {
            empty.withPropertyValues("qr-ivo.payees.only.vpa=only@ybl", "qr-ivo.payees.only.name=Only")
                    .run(context -> assertThat(link(context.getBean(QrIvo.class))).contains("pa=only@ybl"));
            empty.withPropertyValues("qr-ivo.payees.a.vpa=aa@ybl", "qr-ivo.payees.a.name=A",
                            "qr-ivo.payees.default.vpa=dd@ybl", "qr-ivo.payees.default.name=D")
                    .run(context -> assertThat(link(context.getBean(QrIvo.class))).contains("pa=dd@ybl"));
        }

        @Test
        void topLevelSettingsFillInOnlyTheDefaultPayee() {
            twoPayees.withPropertyValues("qr-ivo.merchant-code=9999", "qr-ivo.mode=05", "qr-ivo.org-id=159761")
                    .run(context -> {
                        QrIvo qrIvo = context.getBean(QrIvo.class);
                        assertThat(qrIvo.link(qrIvo.payment().transactionRef("R1").build())).isEqualTo(
                                "upi://pay?pa=buildkart@okaxis&pn=BuildKart&mc=5211&tr=R1&cu=INR"
                                        + "&mode=05&orgid=159761");
                        assertThat(link(qrIvo.forPayee("painter-ravi"))).isEqualTo(RAVI);
                    });
        }

        @Test
        void unclearOrUnknownDefaultFailsAtStartup() {
            assertConfigError(empty.withPropertyValues("qr-ivo.payees.a.vpa=aa@ybl", "qr-ivo.payees.a.name=A",
                            "qr-ivo.payees.b.vpa=bb@ybl", "qr-ivo.payees.b.name=B"),
                    ": qr-ivo.default-payee: required when there are several payees; expected one of a, b");
            assertConfigError(twoPayees.withPropertyValues("qr-ivo.default-payee=typo"),
                    ": qr-ivo.default-payee: Unknown payee 'typo'");
        }
    }

    // ---------- Bad config ----------

    @Nested
    class InvalidConfig {

        @Test
        void everyPayeeIsCheckedAndErrorsNameTheProperty() {
            assertConfigError(twoPayees.withPropertyValues("qr-ivo.payees.painter-ravi.vpa=ravi@",
                            "qr-ivo.payees.painter-ravi.store-id=S-1", "qr-ivo.payees.buildkart.name="),
                    " (3 problems): "
                            + "qr-ivo.payees.buildkart.name: Payee name must not be blank; "
                            + "qr-ivo.payees.painter-ravi.vpa: Invalid UPI ID 'ravi@': expected format name@bank; "
                            + "qr-ivo.payees.painter-ravi.store-id: "
                            + "Store ID 'S-1' may only contain letters and digits");
        }

        @Test
        void badInheritedValueNamesTheTopLevelProperty() {
            assertConfigError(twoPayees.withPropertyValues("qr-ivo.mode=5"),
                    ": qr-ivo.mode: Mode '5' must be exactly 2 digits, e.g. 01");
        }

        @Test
        void badPayeeId() {
            assertConfigError(twoPayees.withPropertyValues("qr-ivo.payees[a/b].vpa=ab@ybl",
                            "qr-ivo.payees[a/b].name=AB"),
                    ": qr-ivo.payees.a/b: Payee ID 'a/b' must be 1 to 64 letters, digits, '.', '-' or '_'");
        }

        @Test
        void definingDefaultTwiceFails() {
            assertConfigError(empty.withPropertyValues("qr-ivo.payee-vpa=shop@okaxis", "qr-ivo.payee-name=Shop",
                            "qr-ivo.payees.default.vpa=other@ybl", "qr-ivo.payees.default.name=Other"),
                    ": qr-ivo.payees.default: qr-ivo.payee-vpa / payee-name already define the payee 'default';"
                            + " use one or the other");
        }

        @Test
        void signingIsCheckedForEachPayee() {
            ApplicationContextRunner signed = twoPayees.withBean(UpiLinkSigner.class, () -> unsigned -> "sig");
            String mode = ".mode: required because links are signed; expected a 2-digit mode, e.g. 05";
            String orgId = ".org-id: required because links are signed; expected your 6-digit organisation ID";

            assertConfigError(signed, " (4 problems): "
                    + "qr-ivo.payees.buildkart" + mode + "; qr-ivo.payees.buildkart" + orgId + "; "
                    + "qr-ivo.payees.painter-ravi" + mode + "; qr-ivo.payees.painter-ravi" + orgId);

            ApplicationContextRunner defaultOk =
                    signed.withPropertyValues("qr-ivo.mode=05", "qr-ivo.org-id=159761");
            assertConfigError(defaultOk, " (2 problems): "
                    + "qr-ivo.payees.painter-ravi" + mode + "; qr-ivo.payees.painter-ravi" + orgId);

            defaultOk.withPropertyValues("qr-ivo.payees.painter-ravi.mode=02",
                    "qr-ivo.payees.painter-ravi.org-id=000001").run(context -> {
                QrIvo ravi = context.getBean(QrIvo.class).forPayee("painter-ravi");
                assertThat(ravi.link(ravi.payment().transactionRef("R1").build()))
                        .endsWith("&tr=R1&cu=INR&mode=02&orgid=000001&sign=sig");
            });
        }
    }

    // ---------- The app's own registry ----------

    @Nested
    class CustomRegistry {

        @Test
        void customRegistryWinsAndConfigStillProvidesTheDefault() {
            twoPayees.withBean(PayeeRegistry.class, () -> registryOf(seller("seller1"))).run(context -> {
                assertThat(context).hasSingleBean(PayeeRegistry.class);
                QrIvo qrIvo = context.getBean(QrIvo.class);

                assertThat(link(qrIvo.forPayee("seller1"))).contains("pa=seller1@upi");
                assertThat(link(qrIvo)).isEqualTo(BUILDKART);
                assertThat(qrIvo.findPayee("painter-ravi")).as("config payees are replaced").isEmpty();
            });
        }

        @Test
        void defaultPayeeCanComeFromTheRegistry() {
            ApplicationContextRunner custom = empty.withPropertyValues("qr-ivo.default-payee=seller1")
                    .withBean(PayeeRegistry.class, () -> registryOf(seller("seller1")));

            custom.run(context -> assertThat(link(context.getBean(QrIvo.class))).contains("pa=seller1@upi"));
            assertConfigError(custom.withPropertyValues("qr-ivo.default-payee=typo"),
                    ": qr-ivo.default-payee: Unknown payee 'typo'");
            assertConfigError(custom.withPropertyValues("qr-ivo.mode=05"), ": qr-ivo.mode: has no effect, because"
                    + " the default payee 'seller1' comes from your PayeeRegistry; set it on that payee");
        }

        @Test
        void registryPayeesAreCheckedWhenUsed() {
            Payee longName = Payee.builder("long").vpa("long@ybl").name("x".repeat(100)).build();
            ApplicationContextRunner custom = empty
                    .withPropertyValues("qr-ivo.payee-vpa=shop@okaxis", "qr-ivo.payee-name=Shop",
                            "qr-ivo.mode=05", "qr-ivo.org-id=159761")
                    .withBean(PayeeRegistry.class, () -> registryOf(longName, seller("seller1")));

            custom.run(context -> assertThatThrownBy(() -> context.getBean(QrIvo.class).forPayee("long"))
                    .hasMessage("Invalid payee 'long': Payee name is 100 chars; max is 99"));
            custom.withBean(UpiLinkSigner.class, () -> unsigned -> "sig").run(context ->
                    assertThatThrownBy(() -> context.getBean(QrIvo.class).forPayee("seller1"))
                            .hasMessage("Invalid payee 'seller1': Signed links need mode (e.g. 05) and orgid"));
        }

        @Test
        void builtInRegistryIsAvailableAndCanBeCombined() {
            twoPayees.run(context -> {
                PayeeRegistry registry = context.getBean(PayeeRegistry.class);
                assertThat(registry).isInstanceOf(ConfigPayeeRegistry.class);
                assertThat(registry.find("painter-ravi")).map(Payee::vpa).contains("ravi@ybl");
                assertThat(registry.find("x")).isEmpty();
            });
        }

        @Test
        void aRegistryAloneDoesNotSwitchQrIvoOn() {
            empty.withBean(PayeeRegistry.class, () -> registryOf(seller("seller1"))).run(context ->
                    assertThat(context).hasNotFailed().doesNotHaveBean(QrIvo.class));
        }

        @Test
        void replacingTheQrIvoBeanStillToleratesIncompleteConfig() {
            QrIvoProperties own = new QrIvoProperties();
            own.setPayeeVpa("own@ybl");
            own.setPayeeName("Own");
            empty.withPropertyValues("qr-ivo.payee-vpa=shop@okaxis") // no name: invalid, but never used
                    .withBean(QrIvo.class, () -> new QrIvo(own))
                    .run(context -> assertThat(context).hasNotFailed());
        }
    }

    // ---------- Endpoints ----------

    @Nested
    class Endpoints {

        private final WebApplicationContextRunner web = new WebApplicationContextRunner()
                .withUserConfiguration(MvcConfig.class)
                .withConfiguration(AutoConfigurations.of(
                        QrIvoAutoConfiguration.class, QrIvoWebAutoConfiguration.class))
                .withPropertyValues(TWO_PAYEES);

        private interface MvcTest {
            void run(MockMvc mvc) throws Exception;
        }

        private void withMvc(WebApplicationContextRunner runner, MvcTest test) {
            runner.run(context -> {
                assertThat(context).hasNotFailed();
                test.run(MockMvcBuilders.webAppContextSetup(context).build());
            });
        }

        private void expectLink(MockMvc mvc, String query, String link) throws Exception {
            mvc.perform(get("/qr-ivo/link?amount=499&note=Order 123" + query))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.link").value(link));
        }

        private void expect404(MockMvc mvc, String path, String payee) throws Exception {
            mvc.perform(get(path).param("payee", payee))
                    .andExpect(status().isNotFound())
                    .andExpect(content().contentTypeCompatibleWith("application/json"))
                    .andExpect(header().string("Cache-Control", "no-store"))
                    .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                    .andExpect(jsonPath("$.error").value("Unknown payee '" + payee + "'"))
                    .andExpect(jsonPath("$.errors.length()").value(1));
        }

        @Test
        void payeeParamPicksAPayeeById() {
            withMvc(web, mvc -> {
                expectLink(mvc, "", BUILDKART);
                expectLink(mvc, "&payee=buildkart", BUILDKART);
                expectLink(mvc, "&payee=painter-ravi", RAVI);
                mvc.perform(get("/qr-ivo/qr?amount=499&note=Order 123&payee=painter-ravi"))
                        .andExpect(status().isOk())
                        .andExpect(content().bytes(UpiQrGenerator.png(RAVI,
                                QrOptions.defaults())));
            });
        }

        @ParameterizedTest
        @ValueSource(strings = {"x", "", " ", "ravi@ybl", "scammer@ybl", "PAINTER-RAVI"})
        void unknownOrBlankPayeeIs404(String payee) {
            withMvc(web, mvc -> {
                expect404(mvc, "/qr-ivo/link", payee);
                expect404(mvc, "/qr-ivo/qr", payee);
            });
        }

        @Test
        void rawUpiIdParamsAreStillIgnored() {
            withMvc(web, mvc -> {
                String scam = "&pa=scammer@ybl&vpa=scammer@ybl&payeeVpa=scammer@ybl&payee-vpa=scammer@ybl"
                        + "&pn=Scam&name=Scam";
                expectLink(mvc, scam, BUILDKART);
                expectLink(mvc, scam + "&payee=painter-ravi", RAVI);
            });
        }

        @Test
        void allowedPayeesLimitsTheParamButNotTheDefault() {
            withMvc(web.withPropertyValues("qr-ivo.web.allowed-payees=painter-ravi"), mvc -> {
                expectLink(mvc, "&payee=painter-ravi", RAVI);
                expectLink(mvc, "", BUILDKART);
                expect404(mvc, "/qr-ivo/link", "buildkart");
                expect404(mvc, "/qr-ivo/qr", "buildkart");
            });
            withMvc(web.withPropertyValues("qr-ivo.web.allowed-payees="), mvc ->
                    expect404(mvc, "/qr-ivo/link", "painter-ravi"));
        }

        @Test
        void otherMistakesWithAKnownPayeeAreStill400() {
            withMvc(web, mvc -> mvc.perform(get("/qr-ivo/link?amount=abc&payee=painter-ravi"))
                    .andExpect(status().isBadRequest()));
        }

        @Test
        void badPayeeFromTheAppsRegistryIsAServerErrorWithoutDetails() {
            PayeeRegistry broken = id -> Optional.of(Payee.builder(id).vpa("secret-bad-vpa").name("S").build());
            withMvc(web.withBean(PayeeRegistry.class, () -> broken), mvc ->
                    assertThatThrownBy(() -> mvc.perform(get("/qr-ivo/link?payee=seller1")))
                            .rootCause().isInstanceOf(IllegalStateException.class)
                            .hasMessage("Payee 'seller1' from the PayeeRegistry is invalid"));
        }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    static class MvcConfig {
    }
}
