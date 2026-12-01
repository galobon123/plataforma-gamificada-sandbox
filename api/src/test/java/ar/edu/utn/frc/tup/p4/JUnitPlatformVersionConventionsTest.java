package ar.edu.utn.frc.tup.p4;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Validates that the JUnit Platform version declared once in the root pom ({@code junit.platform.version})
 * is the single source of truth for every place that hardcodes the {@code junit-platform-console-standalone}
 * jar name: the image Dockerfiles, the runner image test script, the grader agent contract and its test, and
 * the bundle READMEs. If any copy drifts, the agent's {@code --libs} would point to a jar the image no longer
 * ships and every suite would fail at runtime, only in production.
 */
class JUnitPlatformVersionConventionsTest {

    /** Resolves repository root whether running from root or from a module subdirectory. */
    private static final Path REPO_ROOT = Stream.of(".", "..")
            .map(Path::of)
            .filter(p -> Files.exists(p.resolve(".mvn/wrapper/maven-wrapper.properties")))
            .findFirst()
            .orElseThrow(() -> new IllegalStateException("Repository root with .mvn/wrapper could not be found"));

    private static final Path ROOT_POM = REPO_ROOT.resolve("pom.xml");

    private static final Pattern JUNIT_PLATFORM_VERSION_PATTERN =
            Pattern.compile("<junit\\.platform\\.version>([^<]+)</junit\\.platform\\.version>");

    /** Files that must reference the console-standalone jar name built from the declared version. */
    private static final List<Path> VERSION_BEARING_FILES = List.of(
            REPO_ROOT.resolve("images/java21-runner/Dockerfile"),
            REPO_ROOT.resolve("images/java21-junit/Dockerfile"),
            REPO_ROOT.resolve("images/java21-runner/tests/run_tests.sh"),
            REPO_ROOT.resolve("grader-agent/src/main/java/ar/edu/utn/frc/tup/p4/agent/run/RunnerSpec.java"),
            REPO_ROOT.resolve("grader-agent/src/test/java/ar/edu/utn/frc/tup/p4/agent/run/RunnerContainerTest.java"),
            REPO_ROOT.resolve("bundles/java21-junit/unpack-bomb/README.md"),
            REPO_ROOT.resolve("bundles/java21-junit/forged-report/README.md"),
            REPO_ROOT.resolve("bundles/java21-junit/early-exit-zero/README.md")
    );

    // ---------------------------------------------------------------------------------------------
    // Integration / Convention Tests on live repository files
    // ---------------------------------------------------------------------------------------------

    @Test
    @DisplayName("Root pom must declare a non-blank junit.platform.version property")
    void rootPomMustDeclareJUnitPlatformVersion() throws IOException {
        final String version = extractJUnitPlatformVersionFromRootPom();
        assertThat(version).isNotBlank();
    }

    @Test
    @DisplayName("All version-bearing files must exist in the repository")
    void allTargetFilesMustExistInRepository() {
        assertThat(ROOT_POM).exists().isRegularFile();
        for (final Path file : VERSION_BEARING_FILES) {
            assertThat(file).as("Path: %s", file).exists().isRegularFile();
        }
    }

    @Test
    @DisplayName("Every version-bearing file must reference the console-standalone jar of the declared version")
    void everyFileMustReferenceTheDeclaredVersion() throws IOException {
        final String version = extractJUnitPlatformVersionFromRootPom();
        final String expected = "junit-platform-console-standalone-" + version + ".jar";

        for (final Path file : VERSION_BEARING_FILES) {
            assertThat(Files.readString(file))
                    .as("%s must reference %s", REPO_ROOT.relativize(file), expected)
                    .contains(expected);
        }
    }

    @Test
    @DisplayName("No version-bearing file may reference a different console-standalone version")
    void noFileMayReferenceADifferentVersion() throws IOException {
        final String version = extractJUnitPlatformVersionFromRootPom();
        final Pattern anyVersionPattern = Pattern.compile("junit-platform-console-standalone-([0-9]+\\.[0-9]+\\.[0-9]+)\\.jar");

        for (final Path file : VERSION_BEARING_FILES) {
            final Matcher matcher = anyVersionPattern.matcher(Files.readString(file));
            while (matcher.find()) {
                assertThat(matcher.group(1))
                        .as("%s references console-standalone %s but the root pom declares %s",
                                REPO_ROOT.relativize(file), matcher.group(1), version)
                        .isEqualTo(version);
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Unit tests: Average, Edge, and Error cases for parsing and validation logic
    // ---------------------------------------------------------------------------------------------

    @Test
    @DisplayName("Unit: Average case - extracts the declared version from a root pom snippet")
    void unitAverageCaseExtractsVersion() {
        final String pom = "<properties>\n    <junit.platform.version>1.10.2</junit.platform.version>\n</properties>";
        assertThat(extractJUnitPlatformVersionFromContent(pom)).isEqualTo("1.10.2");
    }

    @Test
    @DisplayName("Unit: Error case - a pom without the property fails fast")
    void unitErrorCaseMissingPropertyThrows() {
        final String pom = "<properties>\n    <java.version>21</java.version>\n</properties>";
        assertThatThrownBy(() -> extractJUnitPlatformVersionFromContent(pom))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("junit.platform.version");
    }

    // ---------------------------------------------------------------------------------------------
    // Helper Methods
    // ---------------------------------------------------------------------------------------------

    private static String extractJUnitPlatformVersionFromRootPom() throws IOException {
        return extractJUnitPlatformVersionFromContent(Files.readString(ROOT_POM));
    }

    private static String extractJUnitPlatformVersionFromContent(final String pomContent) {
        final Matcher matcher = JUNIT_PLATFORM_VERSION_PATTERN.matcher(pomContent);
        if (matcher.find()) {
            return matcher.group(1).trim();
        }
        throw new IllegalArgumentException("junit.platform.version property not found in pom content");
    }
}
