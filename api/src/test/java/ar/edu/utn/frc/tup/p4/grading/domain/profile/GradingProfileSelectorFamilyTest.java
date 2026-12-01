package ar.edu.utn.frc.tup.p4.grading.domain.profile;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.p4.grading.GradingProfileFixtures;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * A profile is run by one test framework. The kind of each runtime and every pair of mixed formats are checked in
 * TestRuntimeConformanceTest; these are the cases of mixing across card types.
 */
class GradingProfileSelectorFamilyTest {

    private static GradingProfile withCardTypes(final List<CardType> cardTypes) {
        final GradingProfile base = GradingProfileFixtures.JAVA21_DEFAULT;
        return GradingProfileFixtures.withoutMinimums(base.id(), base.displayName(), base.active(), base.image(), null, null,
                base.cpus(), base.pids(), base.defaultTimeoutSec(), base.defaultMemoryMb(), base.maxTimeoutSec(),
                base.maxMemoryMb(), base.timeoutOptionsSec(), base.memoryOptionsMb(), cardTypes, null);
    }

    private static CardType classCard(final String format) {
        return new CardType("class", "Class", List.of(new CardSelector("classes", "Class", format, 1, 1)));
    }

    private static CardType methodsCard(final String classFormat, final String methodFormat) {
        return new CardType("methods", "Methods", List.of(
                new CardSelector("classes", "Class", classFormat, 1, 1),
                new CardSelector("methods", "Methods", methodFormat, 1, 100)));
    }

    @Test
    @DisplayName("Java and Vitest selectors in different card types are refused")
    void mixedAcrossCards() {
        assertThatThrownBy(() -> withCardTypes(List.of(classCard("java-binary-name"), methodsCard(
                "vitest-test-file", "vitest-test-name"))))
                .isInstanceOf(ProfileInvariantException.class)
                .extracting(error -> ((ProfileInvariantException) error).getField())
                .isEqualTo("card_types");
    }

    @Test
    @DisplayName("a mixed profile would have been run as Vitest, so it never reaches the manifest")
    void aMixedProfileCannotBeBuilt() {
        assertThatThrownBy(() -> withCardTypes(List.of(classCard("java-binary-name"), classCard("vitest-test-file"))))
                .isInstanceOf(ProfileInvariantException.class);
    }
}
