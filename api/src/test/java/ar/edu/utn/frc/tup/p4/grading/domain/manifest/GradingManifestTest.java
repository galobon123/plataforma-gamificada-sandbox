package ar.edu.utn.frc.tup.p4.grading.domain.manifest;

import ar.edu.utn.frc.tup.p4.grading.domain.composition.InvalidCompositionPlanException;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.PlanViolation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GradingManifestTest {

    private static final String IMAGE = "ghcr.io/test/runner@sha256:" + "a".repeat(64);

    private static final long DEFAULT_MAX_TARBALL_BYTES = 10_485_760L;

    private static ManifestLimits limits() {
        return new ManifestLimits(new BigDecimal("2"), 1024, 512, 120, 1_048_576, DEFAULT_MAX_TARBALL_BYTES);
    }

    private static ManifestSuite suite() {
        return new ManifestSuite("basicos", List.of("ej4.BasicTest"), null, 120);
    }

    private static GradingManifest manifest(final String jobId, final String source, final String result,
                                            final List<ManifestSuite> suites) {
        return new GradingManifest(jobId, new RunnerSpec(IMAGE, limits()),
                new ManifestMaterial(source, "/grading-jobs/42/tests.tar", "template/tests"), suites, result);
    }

    @Test
    void validManifestKeepsItsFieldsAndFixedValues() {
        final GradingManifest m = manifest("42", "/grading-jobs/42/source.tar", "/grading-jobs/42/result",
                List.of(suite()));

        assertThat(m.schemaVersion()).isEqualTo(1);
        assertThat(m.overlay()).isEqualTo("TESTS_OVERRIDE_SOURCE");
        assertThat(m.jobId()).isEqualTo("42");
        assertThat(m.suites()).containsExactly(suite());
        assertThat(GradingManifest.pathPrefix("42")).isEqualTo("/grading-jobs/42/");
    }

    @Test
    void rejectsNonNumericJobId() {
        assertThatThrownBy(() -> manifest("gj_01J", "/grading-jobs/gj_01J/source.tar",
                "/grading-jobs/gj_01J/result", List.of(suite())))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("job_id");
    }

    @Test
    void rejectsPathOutsideTheJobPrefix() {
        assertThatThrownBy(() -> manifest("42", "/grading-jobs/43/source.tar", "/grading-jobs/42/result",
                List.of(suite())))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("material.source");
        assertThatThrownBy(() -> manifest("42", "/grading-jobs/42/source.tar", "https://evil/grading-jobs/42/result",
                List.of(suite())))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("result");
    }

    @Test
    void rejectsZeroOrMoreThanOneHundredSuites() {
        assertThatThrownBy(() -> manifest("42", "/grading-jobs/42/source.tar", "/grading-jobs/42/result",
                List.of()))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("suites");
        assertThatThrownBy(() -> manifest("42", "/grading-jobs/42/source.tar", "/grading-jobs/42/result",
                Collections.nCopies(101, suite())))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("101");
    }

    @Test
    void rejectsImageNotPinnedByDigest() {
        assertThatThrownBy(() -> new RunnerSpec("ghcr.io/test/runner:latest", limits()))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("runner.image");
    }

    @Test
    void rejectsLimitsOutOfRange() {
        assertThatThrownBy(() -> new ManifestLimits(BigDecimal.ZERO, 1024, 512, 120, 1_048_576, DEFAULT_MAX_TARBALL_BYTES))
                .hasMessageContaining("runner.limits.cpus");
        assertThatThrownBy(() -> new ManifestLimits(BigDecimal.ONE, 0, 512, 120, 1_048_576, DEFAULT_MAX_TARBALL_BYTES))
                .hasMessageContaining("runner.limits.memory_mb");
        assertThatThrownBy(() -> new ManifestLimits(BigDecimal.ONE, 1024, 0, 120, 1_048_576, DEFAULT_MAX_TARBALL_BYTES))
                .hasMessageContaining("runner.limits.pids");
        assertThatThrownBy(() -> new ManifestLimits(BigDecimal.ONE, 1024, 512, 0, 1_048_576, DEFAULT_MAX_TARBALL_BYTES))
                .hasMessageContaining("runner.limits.timeout_sec");
        assertThatThrownBy(() -> new ManifestLimits(BigDecimal.ONE, 1024, 512, 120, 4095, DEFAULT_MAX_TARBALL_BYTES))
                .hasMessageContaining("runner.limits.max_result_bytes");
        assertThatThrownBy(() -> new ManifestLimits(BigDecimal.ONE, 1024, 512, 120, 2_097_153, DEFAULT_MAX_TARBALL_BYTES))
                .hasMessageContaining("runner.limits.max_result_bytes");
        assertThatThrownBy(() -> new ManifestLimits(BigDecimal.ONE, 1024, 512, 120, 1_048_576, 0))
                .hasMessageContaining("runner.limits.max_tarball_bytes");
        assertThatThrownBy(() -> new ManifestLimits(BigDecimal.ONE, 1024, 512, 120, 1_048_576, -1))
                .hasMessageContaining("runner.limits.max_tarball_bytes");
    }

    @Test
    void rejectsMaxTarballBytesAboveTheAgentExtractionCap() {
        assertThatThrownBy(() -> new ManifestLimits(BigDecimal.ONE, 1024, 512, 120, 1_048_576,
                ManifestLimits.MAX_TARBALL_BYTES + 1))
                .hasMessageContaining("runner.limits.max_tarball_bytes must be at most 52428800");
        assertThat(new ManifestLimits(BigDecimal.ONE, 1024, 512, 120, 1_048_576,
                ManifestLimits.MAX_TARBALL_BYTES).maxTarballBytes()).isEqualTo(52_428_800L);
    }

    @Test
    void rejectsCpusAndPidsAboveTheAgentMaxima() {
        assertThatThrownBy(() -> new ManifestLimits(new BigDecimal("1024.5"), 1024, 512, 120, 1_048_576,
                DEFAULT_MAX_TARBALL_BYTES))
                .hasMessageContaining("runner.limits.cpus must be at most 1024");
        assertThatThrownBy(() -> new ManifestLimits(BigDecimal.ONE, 1024, 1_048_577, 120, 1_048_576,
                DEFAULT_MAX_TARBALL_BYTES))
                .hasMessageContaining("runner.limits.pids must be at most 1048576");
    }

    @Test
    void acceptsTheAgentMaxima() {
        final ManifestLimits limits = new ManifestLimits(new BigDecimal("1024"), 1, 1_048_576, 1, 4096,
                DEFAULT_MAX_TARBALL_BYTES);

        assertThat(limits.cpus()).isEqualByComparingTo("1024");
        assertThat(limits.pids()).isEqualTo(1_048_576);
    }

    @Test
    void acceptsTheEdgesOfTheResultBytesRange() {
        assertThat(new ManifestLimits(BigDecimal.ONE, 1, 1, 1, 4096, DEFAULT_MAX_TARBALL_BYTES).maxResultBytes()).isEqualTo(4096);
        assertThat(new ManifestLimits(BigDecimal.ONE, 1, 1, 1, 2_097_152, DEFAULT_MAX_TARBALL_BYTES).maxResultBytes()).isEqualTo(2_097_152);
    }

    @Test
    void acceptsAndExposesMaxTarballBytes() {
        assertThat(new ManifestLimits(BigDecimal.ONE, 1, 1, 1, 4096, 1).maxTarballBytes()).isEqualTo(1);
        assertThat(new ManifestLimits(BigDecimal.ONE, 1, 1, 1, 4096, 20_971_520L).maxTarballBytes()).isEqualTo(20_971_520L);
    }

    @Test
    void rejectsTestsPathWithLeadingOrTrailingSlash() {
        assertThatThrownBy(() -> new ManifestMaterial("/grading-jobs/42/source.tar", "/grading-jobs/42/tests.tar",
                "/template/tests"))
                .hasMessageContaining("material.tests_path");
        assertThatThrownBy(() -> new ManifestMaterial("/grading-jobs/42/source.tar", "/grading-jobs/42/tests.tar",
                "template/tests/"))
                .hasMessageContaining("material.tests_path");
    }

    // Issue #240: the same rules the agent applies to material.tests_path.
    @ParameterizedTest
    @ValueSource(strings = {".", "./tests", "a/./b", "..", "a/../b", "a//b", "a\\b", "a\tb"})
    void rejectsTestsPathTheAgentWouldReject(final String testsPath) {
        assertThatThrownBy(() -> new ManifestMaterial("/grading-jobs/42/source.tar", "/grading-jobs/42/tests.tar",
                testsPath))
                .hasMessageContaining("material.tests_path");
    }

    @Test
    void rejectsTestsPathLongerThan256Characters() {
        assertThatThrownBy(() -> new ManifestMaterial("/grading-jobs/42/source.tar", "/grading-jobs/42/tests.tar",
                "a".repeat(257)))
                .hasMessageContaining("material.tests_path");
        assertThat(new ManifestMaterial("/grading-jobs/42/source.tar", "/grading-jobs/42/tests.tar",
                "a".repeat(256)).testsPath()).hasSize(256);
    }

    @Test
    void acceptsTestsPathWithDotsInsideASegment() {
        assertThat(new ManifestMaterial("/grading-jobs/42/source.tar", "/grading-jobs/42/tests.tar",
                ".hidden/v1.2/tests").testsPath()).isEqualTo(".hidden/v1.2/tests");
    }

    @Test
    void suiteRejectsMethodsWithMoreThanOneClassAndTimeoutOutOfRange() {
        assertThatThrownBy(() -> new ManifestSuite("s", List.of("A", "B"), List.of("m"), 120))
                .hasMessageContaining("suites[].methods");
        assertThatThrownBy(() -> new ManifestSuite("s", List.of("A"), null, 3601))
                .hasMessageContaining("suites[].timeout_seconds");
        assertThatThrownBy(() -> new ManifestSuite("s", List.of(), null, 120))
                .hasMessageContaining("suites[].classes");
    }

    @Test
    void suiteIdMustFollowTheRunnerContract() {
        for (final String bad : List.of("Básicos", "suite 1", "-a", ".a", "_a", "a.", "x.y.", "a".repeat(65), "a/b")) {
            assertThatThrownBy(() -> new ManifestSuite(bad, List.of("A"), null, 120))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("suites[].id")
                    .hasMessageContaining(bad);
        }
        for (final String good : List.of("a", "A1", "1", "yes", "1.0", "a.b_c-d", "a".repeat(64))) {
            assertThat(new ManifestSuite(good, List.of("A"), null, 120).id()).isEqualTo(good);
        }
    }

    @Test
    void rejectsSuiteIdsThatCollideIgnoringCase() {
        final ManifestSuite lower = new ManifestSuite("a", List.of("A"), null, 120);
        final ManifestSuite upper = new ManifestSuite("A", List.of("B"), null, 120);
        assertThatThrownBy(() -> manifest("42", "/grading-jobs/42/source.tar", "/grading-jobs/42/result",
                List.of(lower, upper)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("duplicate")
                .hasMessageContaining("'A'");
    }

    @Test
    void profileRejectsBrokenValues() {
        assertThatThrownBy(() -> new ManifestProfile("img:latest", BigDecimal.ONE, 1, 1, 1))
                .hasMessageContaining("image");
        assertThatThrownBy(() -> new ManifestProfile(IMAGE, BigDecimal.ZERO, 1, 1, 1))
                .hasMessageContaining("cpus");
        assertThatThrownBy(() -> new ManifestProfile(IMAGE, BigDecimal.ONE, 0, 1, 1))
                .hasMessageContaining("pids");
        assertThatThrownBy(() -> new ManifestProfile(IMAGE, BigDecimal.ONE, 1, 0, 1))
                .hasMessageContaining("default-timeout-sec");
        assertThatThrownBy(() -> new ManifestProfile(IMAGE, BigDecimal.ONE, 1, 1, 0))
                .hasMessageContaining("default-memory-mb");
    }

    @Test
    void suitesListIsImmutable() {
        final GradingManifest m = manifest("42", "/grading-jobs/42/source.tar", "/grading-jobs/42/result",
                new java.util.ArrayList<>(List.of(suite())));
        assertThatThrownBy(() -> m.suites().add(suite())).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void rejectsMoreThanOneHundredClassesInASuite() {
        final List<String> classes = java.util.stream.IntStream.rangeClosed(1, 101)
                .mapToObj(i -> "p.T" + i).toList();
        assertThatThrownBy(() -> new ManifestSuite("s", classes, null, 120))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("suites[].classes")
                .hasMessageContaining("101");
    }

    @Test
    void rejectsMoreThanOneHundredMethodsInASuite() {
        final List<String> methods = java.util.stream.IntStream.rangeClosed(1, 101)
                .mapToObj(i -> "m" + i).toList();
        assertThatThrownBy(() -> new ManifestSuite("s", List.of("p.T1"), methods, 120))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("suites[].methods")
                .hasMessageContaining("101");
    }

    @Test
    void validV3ManifestBuildsAndReturnsSchemaVersion3() {
        final ManifestComponentSpec comp = new ManifestComponentSpec(
                "api-a", "src/api", "tests/components/api-a", List.of(), new RunnerSpec(IMAGE, limits()));
        final ManifestSuite suite = new ManifestSuite("s1", List.of("p.T1"), null, 120, "api-a");
        final GradingManifest m = new GradingManifest("42", null,
                new ManifestMaterial("/grading-jobs/42/source.tar", "/grading-jobs/42/tests.tar", "template/tests"),
                List.of(suite), "/grading-jobs/42/result", null, List.of(comp));

        assertThat(m.schemaVersion()).isEqualTo(3);
        assertThat(m.components()).containsExactly(comp);
        assertThat(m.runner()).isNull();
        assertThat(m.composition()).isNull();
    }

    @Test
    void rejectsV3ManifestWithRootRunner() {
        final ManifestComponentSpec comp = new ManifestComponentSpec(
                "api-a", "src/api", "tests/components/api-a", List.of(), new RunnerSpec(IMAGE, limits()));
        final ManifestSuite suite = new ManifestSuite("s1", List.of("p.T1"), null, 120, "api-a");
        assertThatThrownBy(() -> new GradingManifest("42", new RunnerSpec(IMAGE, limits()),
                new ManifestMaterial("/grading-jobs/42/source.tar", "/grading-jobs/42/tests.tar", "template/tests"),
                List.of(suite), "/grading-jobs/42/result", null, List.of(comp)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("a v3 manifest (components present) must not have a root runner");
    }

    @Test
    void rejectsManifestWithBothCompositionAndComponents() {
        final ManifestComponentSpec comp = new ManifestComponentSpec(
                "api-a", "src/api", "tests/components/api-a", List.of(), new RunnerSpec(IMAGE, limits()));
        final ManifestComposition composition = new ManifestComposition(List.of("api-a"), List.of("api-a"));
        final ManifestSuite suite = new ManifestSuite("s1", List.of("p.T1"), null, 120, "api-a");
        assertThatThrownBy(() -> new GradingManifest("42", null,
                new ManifestMaterial("/grading-jobs/42/source.tar", "/grading-jobs/42/tests.tar", "template/tests"),
                List.of(suite), "/grading-jobs/42/result", composition, List.of(comp)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("a manifest cannot carry both a v2 composition and v3 components");
    }

    @Test
    void rejectsSuiteWithoutComponentIdInV3Manifest() {
        final ManifestComponentSpec comp = new ManifestComponentSpec(
                "api-a", "src/api", "tests/components/api-a", List.of(), new RunnerSpec(IMAGE, limits()));
        final ManifestSuite suite = new ManifestSuite("s1", List.of("p.T1"), null, 120, null);
        assertThatThrownBy(() -> new GradingManifest("42", null,
                new ManifestMaterial("/grading-jobs/42/source.tar", "/grading-jobs/42/tests.tar", "template/tests"),
                List.of(suite), "/grading-jobs/42/result", null, List.of(comp)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("suites[].component_id is required in a per-component manifest, missing in suite 's1'");
    }

    @Test
    void supportComponentAndSelectedComponentCanCoexistInV3Manifest() {
        final ManifestComponentSpec support = new ManifestComponentSpec("db-seed");
        final ManifestComponentSpec selected = new ManifestComponentSpec(
                "api-a", "src/api", "tests/components/api-a", List.of(), new RunnerSpec(IMAGE, limits()));
        final ManifestSuite suite = new ManifestSuite("s1", List.of("p.T1"), null, 120, "api-a");

        final GradingManifest m = new GradingManifest("42", null,
                new ManifestMaterial("/grading-jobs/42/source.tar", "/grading-jobs/42/tests.tar", "template/tests"),
                List.of(suite), "/grading-jobs/42/result", null, List.of(support, selected));

        assertThat(m.schemaVersion()).isEqualTo(3);
        assertThat(m.components()).containsExactly(support, selected);
    }

    @Test
    void rejectsDuplicateComponentIdInV3Manifest() {
        final ManifestComponentSpec comp1 = new ManifestComponentSpec(
                "api-a", "src/api1", "tests/components/api-a1", List.of(), new RunnerSpec(IMAGE, limits()));
        final ManifestComponentSpec comp2 = new ManifestComponentSpec(
                "api-a", "src/api2", "tests/components/api-a2", List.of(), new RunnerSpec(IMAGE, limits()));
        final ManifestSuite suite = new ManifestSuite("s1", List.of("p.T1"), null, 120, "api-a");

        assertThatThrownBy(() -> new GradingManifest("42", null,
                new ManifestMaterial("/grading-jobs/42/source.tar", "/grading-jobs/42/tests.tar", "template/tests"),
                List.of(suite), "/grading-jobs/42/result", null, List.of(comp1, comp2)))
                .isInstanceOf(InvalidCompositionPlanException.class)
                .extracting(e -> ((InvalidCompositionPlanException) e).violation())
                .isEqualTo(PlanViolation.COMPONENT_DUPLICATE);
    }

    @Test
    void manifestComponentSpecSupportComponentOnlyCarriesId() {
        final ManifestComponentSpec support = new ManifestComponentSpec("db-seed");

        assertThat(support.componentId()).isEqualTo("db-seed");
        assertThat(support.sourceRoot()).isNull();
        assertThat(support.testsRoot()).isNull();
        assertThat(support.dependsOn()).isNull();
        assertThat(support.runner()).isNull();
    }

    @Test
    void manifestComponentSpecSelectedCarriesAllFields() {
        final RunnerSpec runner = new RunnerSpec(IMAGE, limits());
        final ManifestComponentSpec selected = new ManifestComponentSpec(
                "api-a", "backend/api-a", "tests/components/api-a", List.of("db-seed"), runner);

        assertThat(selected.componentId()).isEqualTo("api-a");
        assertThat(selected.sourceRoot()).isEqualTo("backend/api-a");
        assertThat(selected.testsRoot()).isEqualTo("tests/components/api-a");
        assertThat(selected.dependsOn()).containsExactly("db-seed");
        assertThat(selected.runner()).isEqualTo(runner);
    }

    @Test
    void manifestComponentSpecRejectsNullOrBlankId() {
        assertThatThrownBy(() -> new ManifestComponentSpec(null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("components[].component_id must not be blank");
        assertThatThrownBy(() -> new ManifestComponentSpec(""))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("components[].component_id must not be blank");
        assertThatThrownBy(() -> new ManifestComponentSpec("   "))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("components[].component_id must not be blank");
    }

    @Test
    void manifestComponentSpecRejectsPartialSelectedFields() {
        final RunnerSpec runner = new RunnerSpec(IMAGE, limits());

        // sourceRoot present, rest null
        assertThatThrownBy(() -> new ManifestComponentSpec("api-a", "src/api", null, null, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("components[].api-a must carry source_root, tests_root, depends_on and runner together, or none of them");

        // runner present, rest null
        assertThatThrownBy(() -> new ManifestComponentSpec("api-a", null, null, null, runner))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("components[].api-a must carry source_root, tests_root, depends_on and runner together, or none of them");

        // sourceRoot, testsRoot, dependsOn present, runner null
        assertThatThrownBy(() -> new ManifestComponentSpec("api-a", "src/api", "tests/api", List.of(), null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("components[].api-a must carry source_root, tests_root, depends_on and runner together, or none of them");

        // runner, sourceRoot, testsRoot present, dependsOn null
        assertThatThrownBy(() -> new ManifestComponentSpec("api-a", "src/api", "tests/api", null, runner))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("components[].api-a must carry source_root, tests_root, depends_on and runner together, or none of them");
    }

    private static ManifestComponentSpec selectedComponent(final String id, final int timeoutSec) {
        final ManifestLimits own = new ManifestLimits(new BigDecimal("2"), 1024, 512, timeoutSec, 1_048_576,
                DEFAULT_MAX_TARBALL_BYTES);
        return new ManifestComponentSpec(id, "src/" + id, "tests/components/" + id, List.of(),
                new RunnerSpec(IMAGE, own));
    }

    private static GradingManifest v3(final List<ManifestComponentSpec> components, final List<ManifestSuite> suites) {
        return new GradingManifest("42", null,
                new ManifestMaterial("/grading-jobs/42/source.tar", "/grading-jobs/42/tests.tar", "template/tests"),
                suites, "/grading-jobs/42/result", null, components);
    }

    @Test
    void runBudgetOfAV3ManifestSumsTheSelectedComponentsDeadlinesAndSkipsSupportOnes() {
        final GradingManifest m = v3(
                List.of(selectedComponent("api-a", 60), new ManifestComponentSpec("db-seed"),
                        selectedComponent("api-b", 120), selectedComponent("web", 30)),
                List.of(new ManifestSuite("s1", List.of("p.T1"), null, 60, "api-a"),
                        new ManifestSuite("s2", List.of("p.T2"), null, 60, "api-b"),
                        new ManifestSuite("s3", List.of("p.T3"), null, 60, "web")));

        // (60 + 30) + (120 + 30) + (30 + 30)
        assertThat(m.runBudgetSeconds()).isEqualTo(300);
    }

    @Test
    void runBudgetOfAV3ManifestWithOneSelectedComponentIsItsTimeoutPlusTheContainerAllowance() {
        final GradingManifest m = v3(List.of(selectedComponent("api-a", 120)),
                List.of(new ManifestSuite("s1", List.of("p.T1"), null, 60, "api-a")));

        assertThat(m.runBudgetSeconds()).isEqualTo(120 + GradingManifest.CONTAINER_ALLOWANCE_SEC);
    }

    @Test
    void runBudgetIsCappedAtTheLargestTimeoutTheWatchdogReads() {
        final GradingManifest m = v3(
                List.of(selectedComponent("api-a", Integer.MAX_VALUE), selectedComponent("api-b", Integer.MAX_VALUE)),
                List.of(new ManifestSuite("s1", List.of("p.T1"), null, 60, "api-a"),
                        new ManifestSuite("s2", List.of("p.T2"), null, 60, "api-b")));

        assertThat(m.runBudgetSeconds()).isEqualTo(GradingManifest.MAX_RUN_BUDGET_SEC);
    }

    @Test
    void theSharedRunBudgetSumsTheTimeoutsPlusTheAllowanceAndHasNoneWithoutComponents() {
        assertThat(GradingManifest.runBudgetOf(List.of(60, 120)))
                .isEqualTo(60 + 120 + 2 * GradingManifest.CONTAINER_ALLOWANCE_SEC);
        assertThat(GradingManifest.runBudgetOf(List.of(Integer.MAX_VALUE, Integer.MAX_VALUE)))
                .isEqualTo(GradingManifest.MAX_RUN_BUDGET_SEC);
        assertThat(GradingManifest.runBudgetOf(List.of())).isNull();
    }

    @Test
    void aManifestWithoutComponentsHasNoRunBudget() {
        final GradingManifest v1 = manifest("42", "/grading-jobs/42/source.tar", "/grading-jobs/42/result",
                List.of(suite()));
        final GradingManifest v2 = new GradingManifest("42", new RunnerSpec(IMAGE, limits()),
                new ManifestMaterial("/grading-jobs/42/source.tar", "/grading-jobs/42/tests.tar", "template/tests"),
                List.of(new ManifestSuite("s1", List.of("p.T1"), null, 60, "api-a")), "/grading-jobs/42/result",
                new ManifestComposition(List.of("api-a", "db-support"), List.of("api-a")), null);

        assertThat(v1.runBudgetSeconds()).isNull();
        assertThat(v2.runBudgetSeconds()).isNull();
    }
}
