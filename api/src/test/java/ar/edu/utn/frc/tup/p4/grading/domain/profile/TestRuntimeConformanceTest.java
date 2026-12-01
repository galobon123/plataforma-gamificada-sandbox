package ar.edu.utn.frc.tup.p4.grading.domain.profile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.p4.grading.GradingProfileFixtures;
import ar.edu.utn.frc.tup.p4.grading.adapter.JacksonManifestWireSize;
import ar.edu.utn.frc.tup.p4.grading.adapter.controller.GradingManifestResponse;
import ar.edu.utn.frc.tup.p4.grading.domain.config.SelectorSyntax;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.GradingManifest;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestInputs;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.RunnerKind;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingProfileCatalog;
import ar.edu.utn.frc.tup.p4.grading.usecase.BuildGradingManifest;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/**
 * The contract every {@link TestRuntime} meets. A new language makes these tests fail until it has its formats, its
 * syntax, its runner kind and a pair of example names below.
 */
class TestRuntimeConformanceTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** A class name and a method name each runtime accepts, as a teacher writes them in grading.yml. */
    private static final Map<TestRuntime, List<String>> EXAMPLES = Map.of(
            TestRuntime.JUNIT, List.of("ej4.BasicTest", "suma"),
            TestRuntime.VITEST, List.of("generated.test.js", "math > adds"),
            TestRuntime.DOTNET, List.of("Exercise.Hidden.AdditionTests", "Adds"));

    /** Names no syntax may accept as a class: empty, blank, paths that leave the folder, separators, controls. */
    private static final List<String> UNSAFE_CLASSES = List.of("", " ", "../a.test.js", "a/../b.test.js",
            "/abs.test.js", "a\\b.test.js", "a\u0000b");

    /** Names no syntax may accept as a method: empty, blank, control characters. */
    private static final List<String> UNSAFE_METHODS = List.of("", " ", "a\nb", "a\u0000b");

    /** The names a ToolSnapshot persists: frozen jobs read them back, so renaming one orphans every stored job. */
    private static final Map<TestRuntime, String> PERSISTED_SYNTAX = Map.of(
            TestRuntime.JUNIT, "JAVA",
            TestRuntime.VITEST, "VITEST",
            TestRuntime.DOTNET, "DOTNET");

    private static GradingProfile profile(final TestRuntime runtime) {
        return withSelectors(runtime.formats().get(0), runtime.formats().get(1));
    }

    private static GradingProfile withSelectors(final String classFormat, final String methodFormat) {
        final GradingProfile base = GradingProfileFixtures.JAVA21_DEFAULT;
        return GradingProfileFixtures.withoutMinimums(base.id(), base.displayName(), base.active(), base.image(), null, null,
                base.cpus(), base.pids(), base.defaultTimeoutSec(), base.defaultMemoryMb(), base.maxTimeoutSec(),
                base.maxMemoryMb(), base.timeoutOptionsSec(), base.memoryOptionsMb(),
                List.of(new CardType("methods", "Methods", List.of(
                        new CardSelector("classes", "Class", classFormat, 1, 1),
                        new CardSelector("methods", "Methods", methodFormat, 1, 100)))), null);
    }

    @Test
    void everyRuntimeHasExampleNames() {
        assertThat(EXAMPLES).containsOnlyKeys(TestRuntime.values());
    }

    @ParameterizedTest
    @EnumSource(TestRuntime.class)
    void theDescriptorIsComplete(final TestRuntime runtime) {
        assertThat(runtime.family()).matches("[a-z][a-z0-9]*");
        assertThat(runtime.formats()).hasSize(2).doesNotHaveDuplicates()
                .allSatisfy(format -> assertThat(format).startsWith(runtime.family() + "-"));
        assertThat(runtime.formats()).containsAll(runtime.kindFormats());
        assertThat(runtime.syntax()).isNotNull().isNotEqualTo(SelectorSyntax.ANY);
        assertThat(runtime.kind()).isNotNull();
        if (runtime != TestRuntime.JUNIT) {
            assertThat(runtime.kindFormats()).as("only the default runtime is chosen without formats").isNotEmpty();
        }
    }

    @Test
    void everyKindAndSyntaxBelongsToExactlyOneRuntime() {
        final List<TestRuntime> runtimes = Arrays.asList(TestRuntime.values());
        // A service kind (DOTNET_WEB, JAVA_WEB) grades hidden HTTP tests against a running service, not
        // selectors a teacher writes in grading.yml: it has no TestRuntime or SelectorSyntax of its own.
        final List<RunnerKind> selectorKinds = Arrays.stream(RunnerKind.values())
                .filter(kind -> kind != RunnerKind.DOTNET_WEB && kind != RunnerKind.JAVA_WEB).toList();

        assertThat(runtimes).extracting(TestRuntime::family).doesNotHaveDuplicates();
        assertThat(runtimes).extracting(TestRuntime::kind).containsExactlyInAnyOrderElementsOf(selectorKinds);
        assertThat(runtimes).extracting(TestRuntime::syntax).containsExactlyInAnyOrder(
                Arrays.stream(SelectorSyntax.values()).filter(syntax -> syntax != SelectorSyntax.ANY)
                        .toArray(SelectorSyntax[]::new));
    }

    @ParameterizedTest
    @EnumSource(TestRuntime.class)
    void theSyntaxAcceptsItsExamplesAndRefusesUnsafeNames(final TestRuntime runtime) {
        final SelectorSyntax syntax = runtime.syntax();
        final List<String> example = EXAMPLES.get(runtime);

        assertThat(syntax.isValidClass(example.get(0))).isTrue();
        assertThat(syntax.isValidMethod(example.get(1))).isTrue();
        assertThat(UNSAFE_CLASSES).noneMatch(syntax::isValidClass);
        assertThat(UNSAFE_METHODS).noneMatch(syntax::isValidMethod);
        // A stored grading.yml is read again with ANY: it must accept what this runtime accepted.
        assertThat(SelectorSyntax.ANY.isValidClass(example.get(0))).isTrue();
        assertThat(SelectorSyntax.ANY.isValidMethod(example.get(1))).isTrue();
    }

    @ParameterizedTest
    @EnumSource(TestRuntime.class)
    void aProfileWithItsFormatsRunsWithIt(final TestRuntime runtime) {
        final GradingProfile profile = profile(runtime);

        assertThat(profile.runtime()).isEqualTo(runtime);
        assertThat(profile.runnerKind()).isEqualTo(runtime.kind());
        assertThat(profile.toManifestProfile().kind()).isEqualTo(runtime.kind());
        assertThat(SelectorSyntax.of(profile)).isEqualTo(runtime.syntax());
    }

    @Test
    void ofPicksTheFirstDeclaredRuntimeWhenFormatsOfTwoAreMixed() {
        // requireOneSelectorFamily refuses this for a profile stored today, but TestRuntime.of() has no such guard
        // of its own: a profile persisted before that rule existed, or read outside it, can still carry formats of
        // more than one family. Pin the tie-break explicitly instead of leaving it to enum declaration order.
        final List<String> vitestAndDotnet = List.of(TestRuntime.VITEST.kindFormats().iterator().next(),
                TestRuntime.DOTNET.kindFormats().iterator().next());

        assertThat(TestRuntime.of(vitestAndDotnet)).isEqualTo(TestRuntime.VITEST);
    }

    @Test
    void aProfileCannotMixTheFormatsOfTwoRuntimes() {
        for (final TestRuntime classes : TestRuntime.values()) {
            for (final TestRuntime methods : TestRuntime.values()) {
                if (classes != methods) {
                    assertThatThrownBy(() -> withSelectors(classes.formats().get(0), methods.formats().get(1)))
                            .as("%s classes with %s methods", classes, methods)
                            .isInstanceOf(ProfileInvariantException.class)
                            .hasMessageContaining("(" + TestRuntime.familyList() + ")");
                }
            }
        }
        assertThat(TestRuntime.familyList()).contains(Arrays.stream(TestRuntime.values())
                .map(runtime -> runtime.family() + "-*").toList());
    }

    @ParameterizedTest
    @EnumSource(TestRuntime.class)
    void theFrozenSyntaxBuildsAManifestOfTheSameKindWithoutTheCatalog(final TestRuntime runtime) throws Exception {
        final ToolSnapshot snapshot = ToolSnapshot.of(profile(runtime));
        final List<String> example = EXAMPLES.get(runtime);
        final String yaml = """
                schemaVersion: 1
                profile: frozen-profile
                suites:
                  - id: basics
                    name: Basics
                    points: 100
                    select: {classes: ["%s"], methods: ["%s"]}
                    scoring: proportional
                """.formatted(example.get(0), example.get(1));
        final ManifestInputs inputs = new ManifestInputs(7L, "frozen-profile", "tests",
                JSON.writeValueAsString(new Yaml(new SafeConstructor(new LoaderOptions())).load(yaml)),
                snapshot.image(), snapshot);
        // An empty catalog: the frozen job must be built from its snapshot alone.
        final GradingProfileCatalog catalog = GradingProfileFixtures.catalog();

        final GradingManifest manifest = new BuildGradingManifest(id -> Optional.of(inputs),
                GradingProfileFixtures.parser(catalog), catalog, new JacksonManifestWireSize(), 1_048_576,
                10_485_760L).build(7L);
        final JsonNode runner = JSON.valueToTree(GradingManifestResponse.from(manifest)).get("runner");

        assertThat(snapshot.selectorSyntax()).isEqualTo(PERSISTED_SYNTAX.get(runtime));
        assertThat(manifest.runner().kind()).isEqualTo(runtime.kind());
        if (runtime.kind() == RunnerKind.JUNIT) {
            assertThat(runner.has("kind")).as("a Java manifest keeps the shape it had before the key").isFalse();
        } else {
            assertThat(runner.get("kind").asText()).isEqualTo(runtime.kind().wire());
        }
    }
}
