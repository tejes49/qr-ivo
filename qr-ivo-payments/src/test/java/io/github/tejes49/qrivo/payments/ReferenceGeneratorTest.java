package io.github.tejes49.qrivo.payments;

import io.github.tejes49.qrivo.core.QrIvoException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.HashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReferenceGeneratorTest {

    @Test
    void makesPrefixAndCrockfordCharacters() {
        ReferenceGenerator references = new ReferenceGenerator("BK");
        assertThat(references.length()).isEqualTo(22);
        for (int i = 0; i < 1000; i++) {
            assertThat(references.next()).matches("BK[0-9A-HJKMNP-TV-Z]{20}");
        }
    }

    @Test
    void defaultHasNoPrefixAndAtLeast100RandomBits() {
        String reference = new ReferenceGenerator().next();
        assertThat(reference).hasSize(ReferenceGenerator.DEFAULT_RANDOM_LENGTH);
        assertThat(ReferenceGenerator.DEFAULT_RANDOM_LENGTH * 5).isGreaterThanOrEqualTo(100);
    }

    @Test
    void hundredThousandReferencesAreUniqueAndUseEveryCharacter() {
        ReferenceGenerator references = new ReferenceGenerator("BK");
        Set<String> seen = new HashSet<>();
        Set<Integer> characters = new HashSet<>();
        for (int i = 0; i < 100_000; i++) {
            String reference = references.next();
            seen.add(reference);
            reference.substring(2).chars().forEach(characters::add);
        }
        assertThat(seen).hasSize(100_000);
        assertThat(characters).hasSize(32);
    }

    @Test
    void allowsExactly35Characters() {
        assertThat(new ReferenceGenerator("A".repeat(15)).next()).hasSize(35);
        assertThat(new ReferenceGenerator("BK", 33).next()).hasSize(35);
        assertThatThrownBy(() -> new ReferenceGenerator("A".repeat(16)))
                .isInstanceOf(QrIvoException.class).hasMessageContaining("max is 35");
        assertThatThrownBy(() -> new ReferenceGenerator("BK", Integer.MAX_VALUE))
                .isInstanceOf(QrIvoException.class).hasMessageContaining("max is 35");
    }

    @Test
    void rejectsTooLittleRandomness() {
        assertThatThrownBy(() -> new ReferenceGenerator("BK", 19))
                .isInstanceOf(QrIvoException.class).hasMessageContaining("at least 20");
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"B-K", "B K", "B_K", "கட", "BK\n"})
    void rejectsOtherCharactersInPrefix(String prefix) {
        assertThatThrownBy(() -> new ReferenceGenerator(prefix))
                .isInstanceOf(QrIvoException.class).hasMessageContaining("only letters and digits");
    }
}
