package ar.edu.utn.frc.tup.p4.shared;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Locale;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

class TestsScopeTest {

    private static final Pattern REPO = Pattern.compile(TestsScope.REPO_PATTERN);

    @ParameterizedTest
    @ValueSource(strings = {"owner/..", "../repo", "owner/.", "./repo", "../..", "./."})
    void repoPatternRejectsDotSegments(final String candidate) {
        assertThat(REPO.matcher(candidate).matches()).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"owner/repo", "my-org/my.repo", "owner/repo.", "a_b/c-d"})
    void repoPatternAcceptsOwnerRepo(final String candidate) {
        assertThat(REPO.matcher(candidate).matches()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"UTN-FRC/Tests", "utn-frc/tests", "Utn-Frc/TESTS"})
    void normalizeRepoLowercasesTheRepository(final String candidate) {
        assertThat(TestsScope.normalizeRepo(candidate)).isEqualTo("utn-frc/tests");
    }

    @Test
    void normalizeRepoIgnoresTheDefaultLocale() {
        final Locale previous = Locale.getDefault();
        Locale.setDefault(Locale.forLanguageTag("tr"));
        try {
            assertThat(TestsScope.normalizeRepo("OWNER/INFO")).isEqualTo("owner/info");
        } finally {
            Locale.setDefault(previous);
        }
    }
}
