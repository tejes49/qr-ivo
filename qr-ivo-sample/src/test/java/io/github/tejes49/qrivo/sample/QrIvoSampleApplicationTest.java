package io.github.tejes49.qrivo.sample;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.tejes49.qrivo.spring.QrIvo;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

// Pinned so the tests pass even if QR_IVO_PAYEE_VPA is set in the shell running them.
@SpringBootTest(properties = {"qr-ivo.payee-vpa=demo@upi", "qr-ivo.payee-name=qr-ivo Demo"})
class QrIvoSampleApplicationTest {

    @Autowired
    WebApplicationContext context;

    @Autowired
    QrIvo qrIvo;

    MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    @Test
    void committedConfigOnlyHasEnvVarPlaceholders() throws Exception {
        // Guards against a real UPI ID ever being committed in application.yml
        try (var in = getClass().getResourceAsStream("/application.yml")) {
            String yml = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            assertThat(yml).contains("payee-vpa: ${QR_IVO_PAYEE_VPA:demo@upi}")
                    .contains("payee-name: ${QR_IVO_PAYEE_NAME:qr-ivo Demo}");
            assertThat(yml.lines().filter(l -> l.contains("@") && !l.trim().startsWith("#")))
                    .containsExactly("  payee-vpa: ${QR_IVO_PAYEE_VPA:demo@upi}");
        }
        assertThat(qrIvo.link(null, null)).startsWith("upi://pay?pa=demo@upi&pn=qr-ivo%20Demo&");
    }

    @Test
    void servesTheDemoPage() throws Exception {
        mvc.perform(get("/index.html"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("/qr-ivo")));
    }

    @Test
    void endpointsWork() throws Exception {
        mvc.perform(get("/qr-ivo/link").param("amount", "1").param("note", "qr-ivo test"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.link").value(
                        "upi://pay?pa=demo@upi&pn=qr-ivo%20Demo&tn=qr-ivo%20test&am=1.00&cu=INR"));
        mvc.perform(get("/qr-ivo/qr").param("amount", "1"))
                .andExpect(status().isOk())
                .andExpect(content().contentType("image/png"));
    }

    @Test
    void sampleCapsTestPaymentsAt100() throws Exception {
        mvc.perform(get("/qr-ivo/link").param("amount", "101"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Amount 101 is more than the maximum allowed 100"));
    }

    @Test
    void lanAddressLookupNeverFails() {
        assertThat(StartupBanner.lanAddresses()).allMatch(ip -> ip.matches("\\d+\\.\\d+\\.\\d+\\.\\d+"));
    }
}
