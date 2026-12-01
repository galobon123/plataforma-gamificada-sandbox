package ar.edu.utn.frc.tup.p4.agent.manifest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** A suite of a Vitest job: test files and, for one file, the names of the tests it keeps. */
class VitestSuiteTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    private static VitestSuite suite(List<String> files, List<String> names) {
        return new VitestSuite("basics", files, names, TIMEOUT);
    }

    @ParameterizedTest
    @ValueSource(strings = {"a.test.js", "dir/a.spec.mjs", "deep/er/a.test.cjs", "with space.test.js",
        "a.test.ts", "dir/a.spec.mts", "deep/er/a.test.cts"})
    void acceptsRelativeTestFiles(String file) {
        assertThat(suite(List.of(file), List.of()).files()).containsExactly(file);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/abs.test.js", "../up.test.js", "a/../b.test.js", "a//b.test.js", "./a.test.js",
        "a\\b.test.js", "a.js", "a.test.js.bak", "tab\t.test.js", ".test.js"})
    void refusesAnythingElse(String file) {
        assertThatThrownBy(() -> suite(List.of(file), List.of())).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void namesNeedExactlyOneFile() {
        assertThat(suite(List.of("a.test.js"), List.of("x > y")).names()).containsExactly("x > y");
        assertThatThrownBy(() -> suite(List.of("a.test.js", "b.test.js"), List.of("x")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("exactly one");
    }

    @Test
    void refusesNoFilesBlankNamesAndControlCharacters() {
        assertThatThrownBy(() -> suite(List.of(), List.of())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> suite(List.of("a.test.js"), List.of(" ")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> suite(List.of("a.test.js"), List.of("bad\nname")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void refusesTooManyFilesAndTooLongNames() {
        List<String> many = IntStream.range(0, 101).mapToObj(i -> "f" + i + ".test.js").toList();
        assertThatThrownBy(() -> suite(many, List.of())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> suite(List.of("a.test.js"), List.of("n".repeat(257))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void refusesAnIdOutsideTheRunnerRule() {
        for (String id : new String[] {"", "-a", "a.", "a b", "x".repeat(65)}) {
            assertThatThrownBy(() -> new VitestSuite(id, List.of("a.test.js"), List.of(), TIMEOUT))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void refusesATimeoutOutsideOneSecondToOneHour() {
        for (Duration timeout : List.of(Duration.ZERO, Duration.ofSeconds(-1), Duration.ofSeconds(3601))) {
            assertThatThrownBy(() -> new VitestSuite("a", List.of("a.test.js"), List.of(), timeout))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(new VitestSuite("a", List.of("a.test.js"), List.of(), Duration.ofSeconds(3600)).timeout())
                .isEqualTo(Duration.ofHours(1));
    }

    @Test
    void keepsImmutableCopies() {
        List<String> files = new java.util.ArrayList<>(List.of("a.test.js"));
        VitestSuite suite = suite(files, Collections.emptyList());
        files.add("b.test.js");

        assertThat(suite.files()).containsExactly("a.test.js");
    }

    @Test
    void theKindNamesRoundTripOnTheWire() {
        for (RunnerKind kind : RunnerKind.values()) {
            assertThat(RunnerKind.fromWire(kind.wire())).contains(kind);
        }
        assertThat(RunnerKind.fromWire("nope")).isEmpty();
    }

    @Test
    void theGradingHoldsOneShapeOfSuitesNeverBothNorNone() {
        VitestSuite vitest = suite(List.of("a.test.js"), List.of());

        assertThatThrownBy(() -> new ManifestGrading(Overlay.TESTS_OVERRIDE_SOURCE, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(new ManifestGrading(Overlay.TESTS_OVERRIDE_SOURCE, List.of(vitest)).vitestSuites())
                .containsExactly(vitest);
    }

    @Test
    void aVitestJobHasNoRunnerSuitesFile() {
        ManifestGrading grading = new ManifestGrading(Overlay.TESTS_OVERRIDE_SOURCE,
                List.of(suite(List.of("a.test.js"), List.of())));
        JobManifest manifest = new JobManifest("1", new ManifestRunner("i@sha256:" + "a".repeat(64),
                new ar.edu.utn.frc.tup.p4.agent.run.RunnerLimits(1, 256, 10, 10), 4096, java.util.OptionalLong.empty(),
                RunnerKind.VITEST),
                new ManifestPaths("/grading-jobs/1/source.tar", "/grading-jobs/1/tests.tar", "t",
                        "/grading-jobs/1/result"), grading);

        assertThatThrownBy(manifest::suitesJson).isInstanceOf(NullPointerException.class);
    }
}
