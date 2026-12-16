package io.github.tejes49.qrivo.sample;

import java.util.Map;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Demo app: one page that shows a UPI QR code and a "Pay with UPI" button.
 *
 * <p>Set your own UPI ID with the {@code QR_IVO_PAYEE_VPA} and {@code QR_IVO_PAYEE_NAME}
 * environment variables, then open the LAN URL printed at startup on your phone. For two payees
 * and a dropdown, set {@code QR_IVO_PAYEE_A_VPA}, {@code QR_IVO_PAYEE_A_NAME},
 * {@code QR_IVO_PAYEE_B_VPA} and {@code QR_IVO_PAYEE_B_NAME} instead.
 */
@SpringBootApplication
public class QrIvoSampleApplication {

    /** The profile in {@code application.yml} that configures payees A and B. */
    static final String TWO_PAYEES = "two-payees";

    /** Created by Spring Boot. */
    public QrIvoSampleApplication() {
    }

    /**
     * Starts the demo, or with {@code razorpay-check} as the first argument only checks Razorpay's test
     * API and exits, see {@link RazorpayTestModeCheck}.
     *
     * @param args command-line arguments
     */
    public static void main(String[] args) {
        if (args.length > 0 && args[0].equals(RazorpayTestModeCheck.COMMAND)) {
            System.exit(RazorpayTestModeCheck.run(args, System.getenv()));
        }
        SpringApplication app = new SpringApplication(QrIvoSampleApplication.class);
        app.setAdditionalProfiles(profilesFor(System.getenv()));
        app.run(args);
    }

    /** Any payee A or B variable turns on two-payee mode, so a forgotten one is reported, not ignored. */
    static String[] profilesFor(Map<String, String> env) {
        boolean twoPayees = env.keySet().stream()
                .anyMatch(name -> name.startsWith("QR_IVO_PAYEE_A_") || name.startsWith("QR_IVO_PAYEE_B_"));
        return twoPayees ? new String[] {TWO_PAYEES} : new String[0];
    }
}
