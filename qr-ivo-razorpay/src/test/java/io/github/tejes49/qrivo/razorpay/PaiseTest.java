package io.github.tejes49.qrivo.razorpay;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PaiseTest {

    @ParameterizedTest
    @CsvSource({"1.00,100,1.00", "499,49900,499.00", "10.50,1050,10.50", "99999999.99,9999999999,99999999.99",
            "0.01,1,0.01", "1E+3,100000,1000.00", "10.500,1050,10.50"})
    void convertsExactlyBothWays(String rupees, long paise, String back) {
        assertThat(Paise.fromRupees(new BigDecimal(rupees))).isEqualTo(paise);
        assertThat(Paise.toRupees(paise).toString()).isEqualTo(back);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0.001", "10.999", "1E+30"})
    void neverRounds(String rupees) {
        assertThatThrownBy(() -> Paise.fromRupees(new BigDecimal(rupees))).isInstanceOf(ArithmeticException.class);
    }

    @Test
    void everyPaisaUpToTenThousandRupeesSurvivesTheRoundTrip() {
        for (long paise = 1; paise <= 1_000_000; paise++) {
            assertThat(Paise.fromRupees(Paise.toRupees(paise))).isEqualTo(paise);
        }
    }
}
