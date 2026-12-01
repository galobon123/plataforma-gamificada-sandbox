package ar.edu.utn.frc.tup.p4.grading.usecase;

import ar.edu.utn.frc.tup.p4.grading.GradingProfileFixtures;
import ar.edu.utn.frc.tup.p4.grading.adapter.controller.GradingManifestResponse;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.ComponentRuntime;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.CompositionPlan;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingConfig;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingSuite;
import ar.edu.utn.frc.tup.p4.grading.domain.config.ScoringMode;
import ar.edu.utn.frc.tup.p4.grading.domain.config.SuiteVisibility;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.GradingManifest;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestComponentSpec;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestSuite;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.RunnerKind;
import ar.edu.utn.frc.tup.p4.grading.usecase.PracticalStarterContractTest.GoldenCase;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * Contract with Practical on the trees it really produces (spec S1 of component-hidden-tests-graded): Practical's
 * save-level regression matrix ({@code StarterMatrixRegressionTest} there) adds each of the ten gradable component
 * stacks to a Spring Boot api and to an ASP.NET api, and {@code practical-produced-trees/<start>+<added>/} holds the
 * tests branch it committed, byte for byte, with the dispatch Practical sends. Every step the api runs (accept-time
 * parse, stored parse, plan, per-component syntax, v3 manifest) must take them and route the starter suite to the added
 * component. Unlike the hand-written goldens of {@link PracticalStarterContractTest}, these cover the console C#
 * descriptor pair and every stack of the contract.
 */
class PracticalProducedTreesContractTest {

    /** Classpath folder of the produced trees. */
    static final String TREES = "/practical-produced-trees";

    private static final ObjectMapper JSON = new ObjectMapper();

    /**
     * Where a component must be routed.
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

    /** The api each tree starts from, by the stack in the folder name before the {@code +}. */
    private static final Map<String, Route> STARTS = Map.of(
            "java-spring-boot", new Route("api", RunnerKind.JAVA_WEB, "java21-spring", "students",
                    "ar.edu.utn.hidden.StudentQueryTest", "components/api"),
            "csharp-aspnet", new Route("api", RunnerKind.DOTNET_WEB, "dotnet10-mstest", "students",
                    "Exercise.Hidden.StudentQueryTests", "components/api"));

    /** The component each tree adds, by the stack in the folder name after the {@code +}. */
    private static final Map<String, Route> ADDED = Map.of(
            "java-console", java("java-backend", RunnerKind.JUNIT, "java21-junit", "JavaBackend"),
            "java-spring-boot", java("java-api", RunnerKind.JAVA_WEB, "java21-spring", "JavaApi"),
            "java-spring-boot-jpa-h2", java("java-jpa", RunnerKind.JAVA_WEB, "java21-spring", "JavaJpa"),
            "csharp-console", csharp("csharp-backend", RunnerKind.DOTNET, "CsharpBackend"),
            "csharp-aspnet-core", csharp("csharp-api", RunnerKind.DOTNET_WEB, "CsharpApi"),
            "csharp-efcore", csharp("csharp-ef", RunnerKind.DOTNET_WEB, "CsharpEf"),
            "javascript-console", vitest("js-console", "hidden/js-console-starter.test.js", "components/js-console"),
            "typescript-console", vitest("ts-console", "hidden/ts-console-starter.test.ts", "components/ts-console"),
            "javascript-frontend", vitest("web", "tests/hidden/web-starter.test.js", "web"),
            "typescript-frontend", vitest("webts", "tests/hidden/webts-starter.test.ts", "webts"));

    static Stream<String> trees() throws IOException, URISyntaxException {
        try (Stream<Path> folders = Files.list(Path.of(
                PracticalProducedTreesContractTest.class.getResource(TREES).toURI()))) {
            return folders.filter(Files::isDirectory).map(folder -> folder.getFileName().toString()).sorted()
                    .toList().stream();
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("trees")
    @DisplayName("the accept-time and stored parses take the grading.yml with the appended starter suite")
    void bothParsesTakeTheStarterSuite(final String name) {
        final GoldenCase tree = tree(name);
        final Route start = start(name);
        final Route added = added(name);

        final GradingConfig config = tree.validate();

        assertThat(config.getProfile()).isEqualTo(start.profileId());
        assertThat(config.getSuites()).extracting(GradingSuite::getId)
                .containsExactly(start.suiteId(), added.suiteId());
        final GradingSuite suite = config.getSuites().get(1);
        assertThat(suite.getName()).isEqualTo(added.componentId() + " starter");
        assertThat(suite.getPoints()).isEqualByComparingTo(BigDecimal.ONE);
        assertThat(suite.getVisibility()).isEqualTo(SuiteVisibility.SCORE);
        assertThat(suite.getScoring()).isEqualTo(ScoringMode.PROPORTIONAL);
        assertThat(suite.getSelect().getClasses()).containsExactly(added.selector());
        assertThat(config.getSuiteToComponent()).containsExactly(Map.entry(start.suiteId(), "api"),
                Map.entry(added.suiteId(), added.componentId()));
        assertThat(config.getSuites().get(0).getPoints()).isEqualByComparingTo(new BigDecimal("100"));
        assertThat(GradingProfileFixtures.parser(GradingProfileFixtures.policy(PracticalStarterContractTest.CATALOG))
                .parseStored(tree.gradingYml()).getSuites()).extracting(GradingSuite::getId)
                .containsExactly(start.suiteId(), added.suiteId());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("trees")
    @DisplayName("the plan gives each component its own stack profile, runner kind and source root")
    void planRoutesEveryComponentToItsOwnStack(final String name) {
        final GoldenCase tree = tree(name);
        final GradingConfig config = tree.validate();

        final CompositionPlan plan = tree.plan(config);

        assertThat(plan.selectedComponentIds()).containsExactly("api", added(name).componentId());
        final Map<String, ComponentRuntime> runtimes = ServiceStackPolicy.perComponent(plan, tree.profileId(),
                tree.jobProfile().runtime().kind(), 4);
        for (final Route route : List.of(start(name), added(name))) {
            assertThat(runtimes.get(route.componentId())).as(route.componentId())
                    .isEqualTo(new ComponentRuntime(route.profileId(), route.kind()));
            assertThat(plan.componentOf(route.suiteId())).contains(route.componentId());
            assertThat(plan.declaredSourceRootOf(route.componentId())).contains(route.sourceRoot());
        }
        assertThatCode(() -> ComponentSelectorSyntaxValidator.validate(config, plan, null, tree.jobSnapshot(),
                tree.componentSnapshots(plan), PracticalStarterContractTest.CATALOG)).doesNotThrowAnyException();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("trees")
    @DisplayName("the v3 manifest runs the starter suite on its component, image and tests root")
    void v3ManifestRunsTheStarterSuiteOnItsComponent(final String name) throws IOException {
        final GoldenCase tree = tree(name);

        final GradingManifest manifest = tree.manifest();

        assertThat(manifest.schemaVersion()).isEqualTo(3);
        for (final Route route : List.of(start(name), added(name))) {
            final ManifestComponentSpec spec = manifest.components().stream()
                    .filter(component -> route.componentId().equals(component.componentId()))
                    .findFirst().orElseThrow();
            assertThat(spec.runner().kind()).as(route.componentId()).isEqualTo(route.kind());
            assertThat(spec.runner().image()).as(route.componentId())
                    .isEqualTo(PracticalStarterContractTest.CATALOG.find(route.profileId()).orElseThrow().image());
            assertThat(spec.sourceRoot()).isEqualTo(route.sourceRoot());
            assertThat(spec.testsRoot()).isEqualTo("tests/components/" + route.componentId());
            final ManifestSuite suite = manifest.suites().stream()
                    .filter(candidate -> route.suiteId().equals(candidate.id()))
                    .findFirst().orElseThrow();
            assertThat(suite.componentId()).isEqualTo(route.componentId());
            assertThat(suite.classes()).containsExactly(route.selector());
        }
        // The wire form is the golden the grader-agent test parses (PracticalProducedTreesBundleTest).
        final JsonNode wire = JSON.readTree(JSON.writeValueAsString(GradingManifestResponse.from(manifest)));
        assertThat(wire).isEqualTo(JSON.readTree(tree.text("manifest-v3.json")));
    }

    private static GoldenCase tree(final String name) {
        try {
            return new GoldenCase(name, Path.of(PracticalProducedTreesContractTest.class.getResource(TREES + "/" + name)
                    .toURI()));
        } catch (final URISyntaxException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static Route start(final String name) {
        return STARTS.get(name.substring(0, name.indexOf('+')));
    }

    private static Route added(final String name) {
        return ADDED.get(name.substring(name.indexOf('+') + 1));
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
