package io.github.tejes49.qrivo.sample;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Demo app: one page that shows a UPI QR code and a "Pay with UPI" button.
 *
 * <p>Set your own UPI ID with the {@code QR_IVO_PAYEE_VPA} and {@code QR_IVO_PAYEE_NAME}
 * environment variables, then open the LAN URL printed at startup on your phone.
 */
@SpringBootApplication
public class QrIvoSampleApplication {

    /** Created by Spring Boot. */
    public QrIvoSampleApplication() {
    }

    /**
     * Starts the demo.
     *
     * @param args command-line arguments
     */
    public static void main(String[] args) {
        SpringApplication.run(QrIvoSampleApplication.class, args);
    }
}
