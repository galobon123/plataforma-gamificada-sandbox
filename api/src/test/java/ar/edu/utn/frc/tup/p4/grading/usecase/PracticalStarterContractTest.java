package ar.edu.utn.frc.tup.p4.grading.usecase;

import ar.edu.utn.frc.tup.p4.grading.GradingProfileFixtures;
import ar.edu.utn.frc.tup.p4.grading.adapter.JacksonManifestWireSize;
import ar.edu.utn.frc.tup.p4.grading.adapter.controller.GradingManifestResponse;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.ComponentRuntime;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.CompositionPlan;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.InvalidCompositionPlanException;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingConfig;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingConfigParser;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingProfileLimitPolicy;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingSuite;
import ar.edu.utn.frc.tup.p4.grading.domain.config.InvalidGradingConfigurationException;
import ar.edu.utn.frc.tup.p4.grading.domain.config.ScoringMode;
import ar.edu.utn.frc.tup.p4.grading.domain.config.SuiteVisibility;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.GradingManifest;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestComponentSpec;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestInputs;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestSuite;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.RunnerKind;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingProfileCatalog;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.CardSelector;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.CardType;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.GradingProfile;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.ToolSnapshot;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Contract with Practical (spec S2 of component-hidden-tests-graded): when a professor adds a gradable component,
 * Practical writes its starter hidden test under {@code tests/components/<id>}, declares it in
 * {@code tests/composition-evaluation.json} and appends one suite selecting it to {@code tests/grading.yml}, mapped in
 * {@code suite_to_component}. The golden trees under {@code practical-starter-contract/} are what Practical produces;
 * every step the api runs on them (accept-time parse, plan, per-component syntax, stored parse, v3 manifest) must accept
 * them and route each starter suite to its own component, stack profile and tests root.
 */
class PracticalStarterContractTest {

    /** Classpath folder of the golden cases. */
    static final String GOLDEN = "/practical-starter-contract/";

    /** The four golden cases. */
    static final List<String> CASES = List.of("a-aspnet-efcore-api-plus-java-backend",
            "b-spring-api-plus-javascript-backend", "c-aspnet-api-plus-javascript-frontend",
            "d-spring-api-plus-csharp-backend");

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final long JOB_ID = 42L;
    private static final String TESTS_PATH = "tests";
    private static final String GITHUB_WRAPPER = "org-challenge-tests-" + "0123456789abcdef".repeat(2) + "01234567/";

    /** The .NET profile the contract names for every C# stack: MSTest type and method selectors. */
    static final GradingProfile DOTNET10_MSTEST = GradingProfileFixtures.withoutMinimums(
            "dotnet10-mstest", ".NET 10 + MSTest", true,
            "ghcr.io/test/dotnet10-mstest@sha256:" + "d".repeat(64), null, null,
            new BigDecimal("2.00"), 256, 120, 1024, 120, 1024,
            List.of(30, 60, 120), List.of(512, 1024),
            List.of(new CardType("class", "Whole class", List.of(
                    new CardSelector("classes", "Class", CardSelector.DOTNET_TYPE_NAME, 1, 1))),
                    new CardType("methods", "Methods", List.of(
                            new CardSelector("classes", "Class", CardSelector.DOTNET_TYPE_NAME, 1, 1),
                            new CardSelector("methods", "Methods", CardSelector.DOTNET_METHOD_NAME, 1, 100)))),
            null);

    /** Every profile a component stack of the contract names, java21-junit for a Java console included. */
    static final GradingProfileCatalog CATALOG = GradingProfileFixtures.catalog(DOTNET10_MSTEST,
            GradingProfileFixtures.JAVA_SPRING, GradingProfileFixtures.NODE22_VITEST,
            GradingProfileFixtures.JAVA21_DEFAULT);

    /** What each case must route: component id to expected runner kind and profile. */
    private record Expected(String componentId, RunnerKind kind, String profileId, String suiteId,
                            String selector) {
    }

    private static final Map<String, List<Expected>> ROUTES = Map.of(
            "a-aspnet-efcore-api-plus-java-backend", List.of(
                    new Expected("api", RunnerKind.DOTNET_WEB, "dotnet10-mstest", "students",
                            "Exercise.Hidden.StudentQueryTests"),
                    new Expected("java-backend", RunnerKind.JAVA_WEB, "java21-spring", "java-backend-starter",
                            "ar.edu.utn.hidden.JavaBackendStarterTest")),
            "b-spring-api-plus-javascript-backend", List.of(
                    new Expected("api", RunnerKind.JAVA_WEB, "java21-spring", "products",
                            "ar.edu.utn.hidden.ProductApiTest"),
                    new Expected("javascript-backend", RunnerKind.VITEST, "node22-vitest",
                            "javascript-backend-starter", "hidden/javascript-backend-starter.test.js")),
            "c-aspnet-api-plus-javascript-frontend", List.of(
                    new Expected("api", RunnerKind.DOTNET_WEB, "dotnet10-mstest", "api",
                            "Exercise.Hidden.ServiceTests"),
                    new Expected("javascript-frontend", RunnerKind.VITEST, "node22-vitest",
                            "javascript-frontend-starter", "tests/hidden/javascript-frontend-starter.test.js")),
            "d-spring-api-plus-csharp-backend", List.of(
                    new Expected("api", RunnerKind.JAVA_WEB, "java21-spring", "greeting",
                            "ar.edu.utn.hidden.GreetingApiTest"),
                    new Expected("csharp-backend", RunnerKind.DOTNET_WEB, "dotnet10-mstest",
                            "csharp-backend-starter", "Exercise.Hidden.CsharpBackendStarterTests")));

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"a-aspnet-efcore-api-plus-java-backend", "b-spring-api-plus-javascript-backend",
            "c-aspnet-api-plus-javascript-frontend", "d-spring-api-plus-csharp-backend"})
    @DisplayName("the accept-time parse takes the grading.yml with the appended starter suite")
    void acceptTimeParseTakesTheStarterSuite(final String name) {
        final GoldenCase golden = GoldenCase.load(name);
        final Expected starter = ROUTES.get(name).get(1);

        final GradingConfig config = golden.validate();

        assertThat(config.getProfile()).isEqualTo(golden.profileId());
        final GradingSuite suite = config.getSuites().get(1);
        assertThat(suite.getId()).isEqualTo(starter.suiteId());
        assertThat(suite.getName()).isEqualTo(starter.componentId() + " starter");
        assertThat(suite.getPoints()).isEqualByComparingTo(BigDecimal.ONE);
        assertThat(suite.getVisibility()).isEqualTo(SuiteVisibility.SCORE);
        assertThat(suite.getScoring()).isEqualTo(ScoringMode.PROPORTIONAL);
        assertThat(suite.getSelect().getClasses()).containsExactly(starter.selector());
        assertThat(config.getSuiteToComponent()).containsExactly(
                Map.entry(ROUTES.get(name).get(0).suiteId(), "api"),
                Map.entry(starter.suiteId(), starter.componentId()));
        // The professor's suite is unchanged by the append.
        assertThat(config.getSuites().get(0).getPoints()).isEqualByComparingTo(new BigDecimal("100"));
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"a-aspnet-efcore-api-plus-java-backend", "b-spring-api-plus-javascript-backend",
            "c-aspnet-api-plus-javascript-frontend", "d-spring-api-plus-csharp-backend"})
    @DisplayName("the stored parse (no catalog) takes the same grading.yml")
    void storedParseTakesTheStarterSuite(final String name) {
        final GoldenCase golden = GoldenCase.load(name);

        final GradingConfig stored = GradingProfileFixtures.parser(GradingProfileFixtures.policy(CATALOG))
                .parseStored(golden.gradingYml());

        assertThat(stored.getSuites()).extracting(GradingSuite::getId)
                .containsExactly(ROUTES.get(name).get(0).suiteId(), ROUTES.get(name).get(1).suiteId());
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"a-aspnet-efcore-api-plus-java-backend", "b-spring-api-plus-javascript-backend",
            "c-aspnet-api-plus-javascript-frontend", "d-spring-api-plus-csharp-backend"})
    @DisplayName("the plan selects the added component and gives it its own stack profile and runner kind")
    void planRoutesEveryComponentToItsOwnStack(final String name) {
        final GoldenCase golden = GoldenCase.load(name);
        final GradingConfig config = golden.validate();

        final CompositionPlan plan = golden.plan(config);

        final List<Expected> routes = ROUTES.get(name);
        assertThat(plan.selectedComponentIds()).containsExactly("api", routes.get(1).componentId());
        final Map<String, ComponentRuntime> runtimes = ServiceStackPolicy.perComponent(plan, golden.profileId(),
                golden.jobProfile().runtime().kind(), 4);
        for (final Expected route : routes) {
            assertThat(runtimes.get(route.componentId()))
                    .as(route.componentId())
                    .isEqualTo(new ComponentRuntime(route.profileId(), route.kind()));
            assertThat(plan.componentOf(route.suiteId())).contains(route.componentId());
            assertThat(plan.declaredSourceRootOf(route.componentId())).contains("components/" + route.componentId());
        }
        // Dispatch-time strict check: every suite is written in the syntax of the runtime of its own component.
        assertThatCode(() -> ComponentSelectorSyntaxValidator.validate(config, plan, null, golden.jobSnapshot(),
                golden.componentSnapshots(plan), CATALOG)).doesNotThrowAnyException();
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"a-aspnet-efcore-api-plus-java-backend", "b-spring-api-plus-javascript-backend",
            "c-aspnet-api-plus-javascript-frontend", "d-spring-api-plus-csharp-backend"})
    @DisplayName("the v3 manifest runs each starter suite on its component, image and tests root")
    void v3ManifestRunsEachStarterSuiteOnItsComponent(final String name) throws Exception {
        final GoldenCase golden = GoldenCase.load(name);

        final GradingManifest manifest = golden.manifest();

        assertThat(manifest.schemaVersion()).isEqualTo(3);
        for (final Expected route : ROUTES.get(name)) {
            final ManifestComponentSpec spec = manifest.components().stream()
                    .filter(component -> route.componentId().equals(component.componentId()))
                    .findFirst().orElseThrow();
            assertThat(spec.runner().kind()).as(route.componentId()).isEqualTo(route.kind());
            assertThat(spec.runner().image()).as(route.componentId())
                    .isEqualTo(CATALOG.find(route.profileId()).orElseThrow().image());
            assertThat(spec.sourceRoot()).isEqualTo("components/" + route.componentId());
            assertThat(spec.testsRoot()).isEqualTo("tests/components/" + route.componentId());
            final ManifestSuite suite = manifest.suites().stream()
                    .filter(candidate -> route.suiteId().equals(candidate.id()))
                    .findFirst().orElseThrow();
            assertThat(suite.componentId()).isEqualTo(route.componentId());
            assertThat(suite.classes()).containsExactly(route.selector());
        }
        // The wire form is the golden the grader-agent test parses (PracticalStarterBundleTest).
        final JsonNode wire = JSON.readTree(JSON.writeValueAsString(GradingManifestResponse.from(manifest)));
        assertThat(wire).isEqualTo(JSON.readTree(golden.text("manifest-v3.json")));
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"a-aspnet-efcore-api-plus-java-backend", "b-spring-api-plus-javascript-backend",
            "c-aspnet-api-plus-javascript-frontend", "d-spring-api-plus-csharp-backend"})
    @DisplayName("deployment precondition: without per-component grading the single-container check refuses them")
    void singleContainerGradingRefusesTheCases(final String name) {
        final GoldenCase golden = GoldenCase.load(name);
        final CompositionPlan plan = golden.plan(golden.validate());

        // Two stacks with different profiles (or a service next to another component) only run per component.
        assertThatThrownBy(() -> ServiceStackPolicy.check(plan, golden.profileId()))
                .isInstanceOf(InvalidCompositionPlanException.class);
    }

    @Test
    @DisplayName("case (a): the angular support component is declared, not graded, and carries no runner")
    void supportComponentIsNotGraded() {
        final GradingManifest manifest = GoldenCase.load(CASES.get(0)).manifest();

        final ManifestComponentSpec web = manifest.components().stream()
                .filter(component -> "web".equals(component.componentId())).findFirst().orElseThrow();
        assertThat(web.runner()).isNull();
        assertThat(web.testsRoot()).isNull();
        assertThat(manifest.components()).extracting(ManifestComponentSpec::componentId)
                .containsExactly("api", "web", "java-backend");
    }

    @Test
    @DisplayName("negative contract: select.files is refused, the starter must use select.classes")
    void selectFilesIsRefused() {
        final GoldenCase golden = GoldenCase.load(CASES.get(1));
        final String yaml = golden.gradingYml().replace("      classes: [hidden/", "      files: [hidden/");

        assertThatThrownBy(() -> golden.validate(yaml))
                .isInstanceOf(InvalidGradingConfigurationException.class)
                .hasMessageContaining("unknown key: field 'files'");
    }

    @Test
    @DisplayName("negative contract: a starter suite worth 0 points is refused")
    void zeroPointStarterIsRefused() {
        final GoldenCase golden = GoldenCase.load(CASES.get(1));
        final String yaml = golden.gradingYml().replace("    points: 1\n", "    points: 0\n");

        assertThatThrownBy(() -> golden.validate(yaml))
                .isInstanceOf(InvalidGradingConfigurationException.class)
                .hasMessageContaining("must be greater than 0");
    }

    @Test
    @DisplayName("negative contract: a starter suite missing from suite_to_component is refused")
    void starterMissingFromTheMapIsRefused() {
        final GoldenCase golden = GoldenCase.load(CASES.get(3));
        final String yaml = golden.gradingYml().replace("  csharp-backend-starter: csharp-backend\n", "");

        assertThatThrownBy(() -> golden.validate(yaml))
                .isInstanceOf(InvalidGradingConfigurationException.class)
                .hasMessageContaining("missing suite")
                .hasMessageContaining("csharp-backend-starter");
    }

    @Test
    @DisplayName("negative contract: an unmapped vitest starter in a Java job is checked as a Java class and refused")
    void unmappedVitestStarterIsCheckedWithTheJobSyntax() {
        final GoldenCase golden = GoldenCase.load(CASES.get(1));
        final String yaml = golden.gradingYml().replace("  javascript-backend-starter: javascript-backend\n", "");

        // Only a suite named in suite_to_component is parsed with the syntax of any runtime; an unmapped one is
        // checked against the job profile (java21-spring) before the map is even read.
        assertThatThrownBy(() -> golden.validate(yaml))
                .isInstanceOf(InvalidGradingConfigurationException.class)
                .hasMessageContaining("is not a valid Java binary name");
    }

    @Test
    @DisplayName("negative contract: a starter mapped to the wrong component fails the dispatch-time syntax check")
    void starterMappedToTheWrongComponentIsRefused() {
        final GoldenCase golden = GoldenCase.load(CASES.get(1));
        final String yaml = golden.gradingYml()
                .replace("  javascript-backend-starter: javascript-backend\n", "  javascript-backend-starter: api\n");
        final GradingConfig config = golden.validate(yaml);
        final CompositionPlan plan = golden.plan(config);

        assertThatThrownBy(() -> ComponentSelectorSyntaxValidator.validate(config, plan, null, golden.jobSnapshot(),
                golden.componentSnapshots(plan), CATALOG))
                .isInstanceOf(InvalidGradingConfigurationException.class);
    }

    /**
     * One golden case: the tests tree Practical writes, plus the dispatch it sends ({@code dispatch.json}).
     *
     * @param name the folder of the case
     * @param root its folder on disk
     */
    record GoldenCase(String name, Path root) {

        static GoldenCase load(final String name) {
            try {
                return new GoldenCase(name, Path.of(PracticalStarterContractTest.class.getResource(GOLDEN + name)
                        .toURI()));
            } catch (final URISyntaxException ex) {
                throw new IllegalStateException(ex);
            }
        }

        String text(final String relative) {
            try {
                return Files.readString(root.resolve(relative), StandardCharsets.UTF_8).replace("\r\n", "\n");
            } catch (final IOException ex) {
                throw new UncheckedIOException(ex);
            }
        }

        String gradingYml() {
            return text("tests/grading.yml");
        }

        private JsonNode dispatch() {
            try {
                return JSON.readTree(text("dispatch.json"));
            } catch (final IOException ex) {
                throw new UncheckedIOException(ex);
            }
        }

        String profileId() {
            return dispatch().path("profile_id").textValue();
        }

        Map<String, String> componentStacks() {
            final Map<String, String> stacks = new LinkedHashMap<>();
            final JsonNode declared = dispatch().path("component_stacks");
            declared.fieldNames().forEachRemaining(id -> stacks.put(id, declared.get(id).textValue()));
            return stacks;
        }

        GradingProfile jobProfile() {
            return CATALOG.find(profileId()).orElseThrow();
        }

        ToolSnapshot jobSnapshot() {
            return ToolSnapshot.of(jobProfile());
        }

        GradingConfig validate() {
            return validate(gradingYml());
        }

        // As PendingJobStep.validate does for a job accepted with a frozen snapshot.
        GradingConfig validate(final String yaml) {
            final GradingConfigParser parser = GradingProfileFixtures.parser(GradingProfileFixtures.policy(CATALOG));
            return parser.validateAndParse(yaml, GradingProfileLimitPolicy.frozen(profileId(), jobSnapshot()));
        }

        /** The stored tests tarball: the whole tests tree inside the GitHub wrapper folder. */
        byte[] testsTarball() {
            final Map<String, String> entries = new LinkedHashMap<>();
            try (Stream<Path> files = Files.walk(root.resolve(TESTS_PATH))) {
                files.filter(Files::isRegularFile).sorted().forEach(file -> entries.put(
                        GITHUB_WRAPPER + root.relativize(file).toString().replace('\\', '/'),
                        text(root.relativize(file).toString())));
            } catch (final IOException ex) {
                throw new UncheckedIOException(ex);
            }
            return tarGz(entries);
        }

        CompositionPlan plan(final GradingConfig config) {
            return CompositionPlanReader.read(config, testsTarball(), componentStacks()).orElseThrow();
        }

        // As PendingJobStep.freezeComponentSnapshots: one snapshot per component whose profile is not the job's.
        Map<String, ToolSnapshot> componentSnapshots(final CompositionPlan plan) {
            final Map<String, ToolSnapshot> snapshots = new LinkedHashMap<>();
            ServiceStackPolicy.perComponent(plan, profileId(), jobProfile().runtime().kind(), 4)
                    .forEach((componentId, runtime) -> {
                        if (!runtime.profileId().equals(profileId())) {
                            snapshots.put(componentId,
                                    ToolSnapshot.of(CATALOG.find(runtime.profileId()).orElseThrow()));
                        }
                    });
            return snapshots;
        }

        GradingManifest manifest() {
            final GradingConfig config = validate();
            final CompositionPlan plan = plan(config);
            final ManifestInputs inputs = new ManifestInputs(JOB_ID, profileId(), TESTS_PATH, toJson(gradingYml()),
                    jobProfile().image(), jobSnapshot(), componentSnapshots(plan));
            return new BuildGradingManifest(id -> id == JOB_ID ? Optional.of(inputs) : Optional.empty(),
                    GradingProfileFixtures.parser(GradingProfileFixtures.policy(CATALOG)), CATALOG,
                    new JacksonManifestWireSize(), 1_048_576, 10_485_760L,
                    id -> CompositionPlanReader.read(config, testsTarball(), componentStacks()))
                    .withPerComponentGrading(true, 4)
                    .build(JOB_ID);
        }

        // GitHub tarballs carry pax headers for names over 100 bytes, as the long starter paths need.
        private static byte[] tarGz(final Map<String, String> entries) {
            final ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (TarArchiveOutputStream tar = new TarArchiveOutputStream(new GzipCompressorOutputStream(out))) {
                tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX);
                for (final Map.Entry<String, String> entry : entries.entrySet()) {
                    final byte[] body = entry.getValue().getBytes(StandardCharsets.UTF_8);
                    final TarArchiveEntry header = new TarArchiveEntry(entry.getKey());
                    header.setSize(body.length);
                    tar.putArchiveEntry(header);
                    tar.write(body);
                    tar.closeArchiveEntry();
                }
            } catch (final IOException ex) {
                throw new UncheckedIOException(ex);
            }
            return out.toByteArray();
        }

        // As PendingJobStep.toJson: the grading_config column holds the grading.yml as JSON.
        private static String toJson(final String yaml) {
            try {
                return JSON.writeValueAsString(new Yaml(new SafeConstructor(new LoaderOptions())).load(yaml));
            } catch (final IOException ex) {
                throw new UncheckedIOException(ex);
            }
        }
    }
}
