package ar.edu.utn.frc.tup.p4.grading.usecase;

import ar.edu.utn.frc.tup.p4.grading.GradingProfileFixtures;
import ar.edu.utn.frc.tup.p4.grading.adapter.JacksonManifestWireSize;
import ar.edu.utn.frc.tup.p4.grading.adapter.controller.GradingManifestResponse;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.ComponentRuntime;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.CompositionPlan;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.InvalidCompositionPlanException;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.PlanViolation;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingConfig;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingSuite;
import ar.edu.utn.frc.tup.p4.grading.domain.config.ScoringMode;
import ar.edu.utn.frc.tup.p4.grading.domain.config.SuiteVisibility;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.GradingManifest;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestComponentSpec;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestInputs;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestSuite;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestUnavailableException;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.RunnerKind;
import ar.edu.utn.frc.tup.p4.grading.usecase.PracticalStarterContractTest.GoldenCase;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Contract with Practical on jobs that grade three or four components of mixed runtimes at once (more than the two
 * of {@link PracticalProducedTreesContractTest}). Each tree under {@code practical-multi-component/} is assembled from
 * the hidden files Practical really wrote for each component in {@code practical-produced-trees/}, with one starter
 * suite per added component and the professor's {@code students} suite on {@code api}. Every step the api runs
 * (accept-time parse, stored parse, plan, per-component runtime, per-component syntax, v3 manifest) must route each
 * suite to its own component, stack profile, image and tests root; a support component (declared, not selected, no
 * stack) stays without a runner; and a fifth graded component is refused by
 * {@code sandbox.composition.max-graded-components} (4).
 */
class PracticalMultiComponentContractTest {

    /** Classpath folder of the multi-component trees. */
    static final String TREES = "/practical-multi-component/";

    /** The cap the deployment configures ({@code sandbox.composition.max-graded-components} default). */
    private static final int MAX_GRADED_COMPONENTS = 4;

    private static final long JOB_ID = 42L;
    private static final ObjectMapper JSON = new ObjectMapper();

    /**
     * Where a graded component must be routed.
     *
     * @param componentId the component id
     * @param kind the runner kind of its stack
     * @param profileId the grading profile of its stack
     * @param suiteId the suite that scores it
     * @param selector what that suite selects
     * @param sourceRoot its source root in the student repository
     */
    private record Route(String componentId, RunnerKind kind, String profileId, String suiteId, String selector,
                         String sourceRoot) {
    }

    private static final Route SPRING_API = new Route("api", RunnerKind.JAVA_WEB, "java21-spring", "students",
            "ar.edu.utn.hidden.StudentQueryTest", "components/api");
    private static final Route ASPNET_API = new Route("api", RunnerKind.DOTNET_WEB, "dotnet10-mstest", "students",
            "Exercise.Hidden.StudentQueryTests", "components/api");

    /** Every accepted tree, with the routes of its graded components in selection order. */
    private static final Map<String, List<Route>> ACCEPTED = Map.of(
            "m3-aspnet-java-jsfe", List.of(ASPNET_API,
                    java("java-jpa", RunnerKind.JAVA_WEB, "java21-spring", "JavaJpa"),
                    vitest("web", "tests/hidden/web-starter.test.js", "web")),
            "m3-spring-cs-tscon", List.of(SPRING_API,
                    csharp("csharp-backend", RunnerKind.DOTNET, "CsharpBackend"),
                    vitest("ts-console", "hidden/ts-console-starter.test.ts", "components/ts-console")),
            "m4-spring-cs-jscon-tsfe", List.of(SPRING_API,
                    csharp("csharp-api", RunnerKind.DOTNET_WEB, "CsharpApi"),
                    vitest("js-console", "hidden/js-console-starter.test.js", "components/js-console"),
                    vitest("webts", "tests/hidden/webts-starter.test.ts", "webts")),
            "m4-aspnet-java-cs-jsfe", List.of(ASPNET_API,
                    java("java-backend", RunnerKind.JUNIT, "java21-junit", "JavaBackend"),
                    csharp("csharp-backend", RunnerKind.DOTNET, "CsharpBackend"),
                    vitest("web", "tests/hidden/web-starter.test.js", "web")),
            "m5-support", List.of(SPRING_API,
                    csharp("csharp-api", RunnerKind.DOTNET_WEB, "CsharpApi"),
                    java("java-backend", RunnerKind.JUNIT, "java21-junit", "JavaBackend"),
                    vitest("web", "tests/hidden/web-starter.test.js", "web")));

    /** The support component of a tree: declared in components[], not selected, no stack, no suite. */
    private static final Map<String, String> SUPPORT = Map.of(
            "m3-aspnet-java-jsfe", "admin",
            "m5-support", "js-console");

    /** Every component of a tree in declaration order, which the v3 manifest keeps. */
    private static final Map<String, List<String>> DECLARED = Map.of(
            "m3-aspnet-java-jsfe", List.of("api", "java-jpa", "web", "admin"),
            "m3-spring-cs-tscon", List.of("api", "csharp-backend", "ts-console"),
            "m4-spring-cs-jscon-tsfe",
            List.of("api", "csharp-api", "js-console", "webts"),
            "m4-aspnet-java-cs-jsfe",
            List.of("api", "java-backend", "csharp-backend", "web"),
            "m5-support", List.of("api", "csharp-api", "java-backend", "js-console", "web"));

    /** Five graded components: one over the cap. */
    private static final String FIVE_GRADED = "m5-refused";

    static Stream<String> accepted() {
        return ACCEPTED.keySet().stream().sorted();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("accepted")
    @DisplayName("the accept-time and stored parses take one starter suite per added component")
    void bothParsesTakeEveryStarterSuite(final String name) {
        final GoldenCase tree = tree(name);
        final List<Route> routes = ACCEPTED.get(name);

        final GradingConfig config = tree.validate();

        assertThat(config.getProfile()).isEqualTo(routes.get(0).profileId());
        assertThat(config.getSuites()).extracting(GradingSuite::getId)
                .containsExactlyElementsOf(routes.stream().map(Route::suiteId).toList());
        assertThat(config.getSuites().get(0).getPoints()).isEqualByComparingTo(new BigDecimal("100"));
        for (final Route route : routes.subList(1, routes.size())) {
            final GradingSuite suite = config.getSuites().stream()
                    .filter(candidate -> route.suiteId().equals(candidate.getId())).findFirst().orElseThrow();
            assertThat(suite.getName()).isEqualTo(route.componentId() + " starter");
            assertThat(suite.getPoints()).isEqualByComparingTo(BigDecimal.ONE);
            assertThat(suite.getVisibility()).isEqualTo(SuiteVisibility.SCORE);
            assertThat(suite.getScoring()).isEqualTo(ScoringMode.PROPORTIONAL);
            assertThat(suite.getSelect().getClasses()).containsExactly(route.selector());
        }
        assertThat(config.getSuiteToComponent()).containsExactlyEntriesOf(routes.stream()
                .collect(Collectors.toMap(Route::suiteId, Route::componentId,
                        (left, right) -> left, LinkedHashMap::new)));
        assertThat(GradingProfileFixtures.parser(GradingProfileFixtures.policy(PracticalStarterContractTest.CATALOG))
                .parseStored(tree.gradingYml()).getSuites()).extracting(GradingSuite::getId)
                .containsExactlyElementsOf(routes.stream().map(Route::suiteId).toList());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("accepted")
    @DisplayName("the plan gives every graded component its own stack profile, runner kind and source root")
    void planRoutesEveryComponentToItsOwnStack(final String name) {
        final GoldenCase tree = tree(name);
        final List<Route> routes = ACCEPTED.get(name);
        final GradingConfig config = tree.validate();

        final CompositionPlan plan = tree.plan(config);

        assertThat(plan.selectedComponentIds())
                .containsExactlyElementsOf(routes.stream().map(Route::componentId).toList());
        assertThat(plan.componentIds()).containsExactlyElementsOf(DECLARED.get(name));
        final Map<String, ComponentRuntime> runtimes = ServiceStackPolicy.perComponent(plan, tree.profileId(),
                tree.jobProfile().runtime().kind(), MAX_GRADED_COMPONENTS);
        assertThat(runtimes).hasSize(routes.size());
        for (final Route route : routes) {
            assertThat(runtimes.get(route.componentId())).as(route.componentId())
                    .isEqualTo(new ComponentRuntime(route.profileId(), route.kind()));
            assertThat(plan.componentOf(route.suiteId())).contains(route.componentId());
            assertThat(plan.declaredSourceRootOf(route.componentId())).contains(route.sourceRoot());
            assertThat(plan.isGraded(route.componentId())).isTrue();
        }
        Optional.ofNullable(SUPPORT.get(name)).ifPresent(support -> {
            assertThat(plan.isGraded(support)).isFalse();
            assertThat(runtimes).doesNotContainKey(support);
        });
        // Dispatch-time strict check: every suite is written in the syntax of the runtime of its own component.
        assertThatCode(() -> ComponentSelectorSyntaxValidator.validate(config, plan, null, tree.jobSnapshot(),
                tree.componentSnapshots(plan), PracticalStarterContractTest.CATALOG)).doesNotThrowAnyException();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("accepted")
    @DisplayName("the v3 manifest has one entry per graded component, with its own image, kind and tests root")
    void v3ManifestRunsEverySuiteOnItsComponent(final String name) throws IOException {
        final GoldenCase tree = tree(name);
        final List<Route> routes = ACCEPTED.get(name);

        final GradingManifest manifest = tree.manifest();

        assertThat(manifest.schemaVersion()).isEqualTo(3);
        assertThat(manifest.components()).extracting(ManifestComponentSpec::componentId)
                .containsExactlyElementsOf(DECLARED.get(name));
        assertThat(manifest.components()).filteredOn(component -> component.runner() != null)
                .extracting(ManifestComponentSpec::componentId)
                .containsExactlyElementsOf(routes.stream().map(Route::componentId).toList());
        assertThat(manifest.suites()).extracting(ManifestSuite::id)
                .containsExactlyElementsOf(routes.stream().map(Route::suiteId).toList());
        for (final Route route : routes) {
            final ManifestComponentSpec spec = manifest.components().stream()
                    .filter(component -> route.componentId().equals(component.componentId()))
                    .findFirst().orElseThrow();
            assertThat(spec.runner().kind()).as(route.componentId()).isEqualTo(route.kind());
            assertThat(spec.runner().image()).as(route.componentId()).isEqualTo(
                    PracticalStarterContractTest.CATALOG.find(route.profileId()).orElseThrow().image());
            assertThat(spec.sourceRoot()).isEqualTo(route.sourceRoot());
            assertThat(spec.testsRoot()).isEqualTo("tests/components/" + route.componentId());
            final ManifestSuite suite = manifest.suites().stream()
                    .filter(candidate -> route.suiteId().equals(candidate.id()))
                    .findFirst().orElseThrow();
            assertThat(suite.componentId()).isEqualTo(route.componentId());
            assertThat(suite.classes()).containsExactly(route.selector());
        }
        Optional.ofNullable(SUPPORT.get(name)).ifPresent(support -> {
            final ManifestComponentSpec spec = manifest.components().stream()
                    .filter(component -> support.equals(component.componentId())).findFirst().orElseThrow();
            assertThat(spec.runner()).isNull();
            assertThat(spec.testsRoot()).isNull();
        });
        // The components run one after the other: the job's run budget is the sum of their own timeouts plus the
        // container allowance of each, so it grows with every graded component.
        assertThat(manifest.runBudgetSeconds()).isEqualTo(manifest.components().stream()
                .filter(component -> component.runner() != null)
                .mapToInt(component -> component.runner().limits().timeoutSec()
                        + GradingManifest.CONTAINER_ALLOWANCE_SEC)
                .sum());
        // The wire form is the golden the grader-agent test parses (PracticalMultiComponentBundleTest).
        final JsonNode wire = JSON.readTree(JSON.writeValueAsString(GradingManifestResponse.from(manifest)));
        assertThat(wire).isEqualTo(JSON.readTree(tree.text("manifest-v3.json")));
    }

    @Test
    @DisplayName("five graded components parse and plan, but the cap of four refuses them: COMPONENT_LIMIT_EXCEEDED")
    void fiveGradedComponentsAreRefused() {
        final GoldenCase tree = tree(FIVE_GRADED);
        final GradingConfig config = tree.validate();
        final CompositionPlan plan = tree.plan(config);

        // The parse and the plan carry no cap: the refusal comes from the per-component runtime decision, which
        // PendingJobStep.freezeComponentSnapshots (dispatch) and BuildGradingManifest both run.
        assertThat(config.getSuites()).hasSize(5);
        assertThat(plan.selectedComponentIds()).containsExactly("api", "csharp-api", "java-backend", "js-console",
                "web");
        assertThatThrownBy(() -> ServiceStackPolicy.perComponent(plan, tree.profileId(),
                tree.jobProfile().runtime().kind(), MAX_GRADED_COMPONENTS))
                .isInstanceOfSatisfying(InvalidCompositionPlanException.class,
                        ex -> assertThat(ex.violation()).isEqualTo(PlanViolation.COMPONENT_LIMIT_EXCEEDED));
        assertThatThrownBy(() -> manifestWithoutSnapshots(tree, config, plan))
                .isInstanceOf(ManifestUnavailableException.class)
                .hasMessageContaining("COMPONENT_LIMIT_EXCEEDED");
        // With a cap of five the same tree is routed: the limit is the only thing refusing it.
        assertThat(ServiceStackPolicy.perComponent(plan, tree.profileId(), tree.jobProfile().runtime().kind(),
                MAX_GRADED_COMPONENTS + 1)).hasSize(5);
    }

    @Test
    @DisplayName("the same five components with one of them a support component are accepted: only graded ones count")
    void fiveDeclaredWithOneSupportAreAccepted() {
        final GoldenCase tree = tree("m5-support");
        final CompositionPlan plan = tree.plan(tree.validate());

        assertThat(plan.componentIds()).hasSize(5);
        assertThat(plan.selectedComponentIds()).hasSize(MAX_GRADED_COMPONENTS);
        assertThatCode(() -> ServiceStackPolicy.perComponent(plan, tree.profileId(),
                tree.jobProfile().runtime().kind(), MAX_GRADED_COMPONENTS)).doesNotThrowAnyException();
    }

    // As GoldenCase.manifest, without freezing the component snapshots first (which already runs perComponent):
    // shows the manifest builder applies the same cap on its own.
    private static GradingManifest manifestWithoutSnapshots(final GoldenCase tree, final GradingConfig config,
                                                            final CompositionPlan plan) {
        final ManifestInputs inputs = new ManifestInputs(JOB_ID, tree.profileId(), "tests",
                toJson(tree.gradingYml()), tree.jobProfile().image(), tree.jobSnapshot(), Map.of());
        return new BuildGradingManifest(id -> id == JOB_ID ? Optional.of(inputs) : Optional.empty(),
                GradingProfileFixtures.parser(GradingProfileFixtures.policy(PracticalStarterContractTest.CATALOG)),
                PracticalStarterContractTest.CATALOG, new JacksonManifestWireSize(), 1_048_576, 10_485_760L,
                id -> Optional.of(plan))
                .withPerComponentGrading(true, MAX_GRADED_COMPONENTS)
                .build(JOB_ID);
    }

    private static String toJson(final String yaml) {
        try {
            return JSON.writeValueAsString(new Yaml(new SafeConstructor(new LoaderOptions())).load(yaml));
        } catch (final IOException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static GoldenCase tree(final String name) {
        try {
            return new GoldenCase(name, Path.of(PracticalMultiComponentContractTest.class.getResource(TREES + name)
                    .toURI()));
        } catch (final URISyntaxException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static Route java(final String id, final RunnerKind kind, final String profileId, final String type) {
        return new Route(id, kind, profileId, id + "-starter", "ar.edu.utn.hidden." + type + "StarterTest",
                "components/" + id);
    }

    private static Route csharp(final String id, final RunnerKind kind, final String type) {
        return new Route(id, kind, "dotnet10-mstest", id + "-starter", "Exercise.Hidden." + type + "StarterTests",
                "components/" + id);
    }

    private static Route vitest(final String id, final String selector, final String sourceRoot) {
        return new Route(id, RunnerKind.VITEST, "node22-vitest", id + "-starter", selector, sourceRoot);
    }
}
