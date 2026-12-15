package io.github.tejes49.qrivo.sample;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.tejes49.qrivo.core.QrIvoException;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/** The sample with payees A and B. The UPI IDs here are made up. */
@SpringBootTest(properties = {
        "QR_IVO_PAYEE_A_VPA=demo-a@upi", "QR_IVO_PAYEE_A_NAME=Demo A",
        "QR_IVO_PAYEE_B_VPA=demo-b@upi", "QR_IVO_PAYEE_B_NAME=Demo B"})
@ActiveProfiles(QrIvoSampleApplication.TWO_PAYEES)
class TwoPayeesTest {

    private static final String LINK_A = "upi://pay?pa=demo-a@upi&pn=Demo%20A&am=1.00&cu=INR";
    private static final String LINK_B = "upi://pay?pa=demo-b@upi&pn=Demo%20B&am=1.00&cu=INR";

    @Autowired
    WebApplicationContext context;

    MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    @Test
    void eachPayeeHasItsOwnLinkAndTheFirstIsTheDefault() throws Exception {
        mvc.perform(get("/qr-ivo/link?amount=1&payee=a")).andExpect(jsonPath("$.link").value(LINK_A));
        mvc.perform(get("/qr-ivo/link?amount=1&payee=b")).andExpect(jsonPath("$.link").value(LINK_B));
        mvc.perform(get("/qr-ivo/link?amount=1")).andExpect(jsonPath("$.link").value(LINK_A));
        mvc.perform(get("/qr-ivo/link?amount=1&payee=c")).andExpect(status().isNotFound());
    }

    @Test
    void dropdownGetsIdsAndNamesButNoUpiIds() throws Exception {
        mvc.perform(get("/payees")).andExpect(status().isOk())
                .andExpect(content().string(
                        "[{\"id\":\"a\",\"name\":\"Demo A\"},{\"id\":\"b\",\"name\":\"Demo B\"}]"));
    }

    @Test
    void theDemoCapAppliesToBothPayees() throws Exception {
        mvc.perform(get("/qr-ivo/link?amount=101&payee=b")).andExpect(status().isBadRequest());
    }

    @Test
    void anyPayeeVariableTurnsOnTwoPayeeMode() {
        assertThat(QrIvoSampleApplication.profilesFor(Map.of("QR_IVO_PAYEE_B_NAME", "B")))
                .containsExactly("two-payees");
        assertThat(QrIvoSampleApplication.profilesFor(Map.of("QR_IVO_PAYEE_VPA", "x", "PATH", "y"))).isEmpty();
    }

    @Test
    void aForgottenVariableStopsTheAppInsteadOfUsingAPlaceholder() {
        SpringApplicationBuilder app = new SpringApplicationBuilder(QrIvoSampleApplication.class)
                .web(WebApplicationType.NONE).profiles(QrIvoSampleApplication.TWO_PAYEES);

        assertThatThrownBy(() -> app.run("--QR_IVO_PAYEE_A_VPA=demo-a@upi", "--QR_IVO_PAYEE_A_NAME=Demo A",
                "--QR_IVO_PAYEE_B_VPA=", "--QR_IVO_PAYEE_B_NAME=Demo B"))
                .rootCause().isInstanceOf(QrIvoException.class)
                .hasMessage("Invalid qr-ivo configuration: "
                        + "qr-ivo.payees.b.vpa: Payee UPI ID must not be blank");
    }
}
