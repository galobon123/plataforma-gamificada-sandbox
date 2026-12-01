package ar.edu.utn.frc.tup.p4.agent.run;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Extensions {@link TestLanguage#JAVASCRIPT} refuses; the ones it keeps are covered by {@code TestsArchiveJavaScriptTest}. */
class TestsArchiveJavaScriptBoundaryTest {

    private static final String TESTS_PATH = "specs/unit/";
    private static final String BASE = "owner-repo-sha/" + TESTS_PATH;

    @ParameterizedTest(name = "ignored extension: {0}")
    @ValueSource(strings = {"TEST.JS", "test.MJS", "test.jsx"})
    @DisplayName("Uppercase and JSX extensions are not test sources")
    void ignoresUppercaseAndJsxExtensions(final String fileName) {
        byte[] tar = new TarFixtures.Builder()
                .file(BASE + fileName, "content")
                .build();

        assertThatThrownBy(() -> TestsArchive.repack(tar, TESTS_PATH, TestLanguage.JAVASCRIPT))
                .isInstanceOf(RunException.class)
                .hasMessageContaining("no test source");
    }
}
