package ar.edu.utn.frc.tup.p4.grading.usecase;

import ar.edu.utn.frc.tup.p4.grading.GradingProfileFixtures;
import ar.edu.utn.frc.tup.p4.grading.adapter.JacksonManifestWireSize;
import ar.edu.utn.frc.tup.p4.grading.adapter.controller.GradingManifestResponse;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.CompositionPlan;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.CompositionPlanSource;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.InvalidCompositionPlanException;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.PlanViolation;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingLimits;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.GradingManifest;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestComponentSpec;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestInputs;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestSuite;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestUnavailableException;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.RunnerKind;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingProfileCatalog;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.ToolSnapshot;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A job whose persisted inputs carry a composition gets a manifest {@code schema_version: 2} with its components,
 * selection and suite components; when per-component grading is enabled, it gets a {@code schema_version: 3} manifest.
 * Every other job keeps the unchanged v1 manifest.
 */
class BuildGradingManifestCompositionTest {

    private static final String CONFIG_JSON = "{\"schemaVersion\":1,\"profile\":\"java21-junit\",\"suites\":["
            + "{\"id\":\"a-basic\",\"name\":\"A\",\"points\":60,\"select\":{\"classes\":[\"ej4.ABasic\"]},"
            + "\"scoring\":\"proportional\"},"
            + "{\"id\":\"ui-smoke\",\"name\":\"UI\",\"points\":40,\"select\":{\"classes\":[\"ej4.UiSmoke\"]},"
            + "\"scoring\":\"proportional\"}],"
            + "\"suite_to_component\":{\"a-basic\":\"api-a\",\"ui-smoke\":\"web-ui\"}}";
    private static final ManifestInputs JOB = new ManifestInputs(42L, "java21-junit", "tests/generated", CONFIG_JSON);
    private static final CompositionPlan PLAN = CompositionPlan.of(
            List.of("api-a", "api-b", "web-ui"), List.of("api-a", "web-ui"), suites());

    private static final String OTHER_IMAGE = "ghcr.io/test/spring-boot@sha256:" + "d".repeat(64);
    private static final ToolSnapshot OTHER_SNAPSHOT = new ToolSnapshot(OTHER_IMAGE, "1.0",
            new BigDecimal("2.00"), 512, 60, 1024, 60, 1024, "JAVA");

    private static String configJson(final Map<String, String> suiteToComponent) {
        final StringBuilder sb = new StringBuilder();
        sb.append("{\"schemaVersion\":1,\"profile\":\"java21-junit\",\"suites\":[");
        int index = 0;
        for (final String suiteId : suiteToComponent.keySet()) {
            if (index > 0) {
                sb.append(",");
            }
            sb.append("{\"id\":\"").append(suiteId).append("\",\"name\":\"").append(suiteId).append("\",\"points\":50,")
                    .append("\"select\":{\"classes\":[\"ej4.Test\"]},\"scoring\":\"proportional\"}");
            index++;
        }
        sb.append("],\"suite_to_component\":{");
        index = 0;
        for (final Map.Entry<String, String> entry : suiteToComponent.entrySet()) {
            if (index > 0) {
                sb.append(",");
            }
            sb.append("\"").append(entry.getKey()).append("\":\"").append(entry.getValue()).append("\"");
            index++;
        }
        sb.append("}}");
        return sb.toString();
    }

    private static Map<String, String> suites() {
        final Map<String, String> map = new LinkedHashMap<>();
        map.put("a-basic", "api-a");
        map.put("ui-smoke", "web-ui");
        return map;
    }

    private static BuildGradingManifest useCase(final CompositionPlanSource plans) {
        final GradingProfileCatalog catalog = GradingProfileFixtures.catalog();
        return new BuildGradingManifest(id -> id == JOB.jobId() ? Optional.of(JOB) : Optional.empty(),
                GradingProfileFixtures.parser(catalog), catalog, new JacksonManifestWireSize(), 1_048_576,
                10_485_760L, plans);
    }

    private static BuildGradingManifest useCase(final ManifestInputs inputs, final CompositionPlanSource plans) {
        final GradingProfileCatalog catalog = GradingProfileFixtures.catalog(
                GradingProfileFixtures.JAVA21_DEFAULT, GradingProfileFixtures.JAVA_SPRING);
        return new BuildGradingManifest(id -> id == inputs.jobId() ? Optional.of(inputs) : Optional.empty(),
                GradingProfileFixtures.parser(catalog), catalog, new JacksonManifestWireSize(), 1_048_576,
                10_485_760L, plans);
    }

    @Test
    @DisplayName("a composition job gets components, selection and the component of every suite")
    void compositionJobGetsAV2Manifest() throws Exception {
        final GradingManifest manifest = useCase(id -> Optional.of(PLAN)).build(42L);

        assertThat(manifest.composition()).isNotNull();
        assertThat(manifest.composition().components()).containsExactly("api-a", "api-b", "web-ui");
        assertThat(manifest.composition().selectedComponents()).containsExactly("api-a", "web-ui");
        assertThat(manifest.suites()).extracting(ManifestSuite::componentId).containsExactly("api-a", "web-ui");
        assertThat(new ObjectMapper().writeValueAsString(
                ar.edu.utn.frc.tup.p4.grading.adapter.controller.GradingManifestResponse.from(manifest)))
                .contains("\"schema_version\":2");
    }

    @Test
    @DisplayName("a job without plan keeps the v1 manifest")
    void jobWithoutPlanKeepsV1() {
        final GradingManifest manifest = useCase(id -> Optional.empty()).build(42L);

        assertThat(manifest.composition()).isNull();
        assertThat(manifest.suites()).extracting(ManifestSuite::componentId).containsOnlyNulls();
    }

    @Test
    @DisplayName("a broken composition makes the manifest unavailable, never a v1 manifest")
    void brokenCompositionIsUnavailable() {
        final BuildGradingManifest useCase = useCase(id -> {
            throw new InvalidCompositionPlanException(PlanViolation.COMPOSITION_INCOMPLETE);
        });

        assertThatThrownBy(() -> useCase.build(42L))
                .isInstanceOf(ManifestUnavailableException.class)
                .hasMessageContaining("COMPOSITION_INCOMPLETE");
    }

    @Test
    @DisplayName("a stored tests tarball that cannot be read makes the manifest unavailable, not a server error")
    void unreadableTarballIsUnavailable() {
        final BuildGradingManifest useCase = useCase(id -> {
            throw new TarballEntryException("Tarball could not be read as a .tar.gz");
        });

        assertThatThrownBy(() -> useCase.build(42L))
                .isInstanceOf(ManifestUnavailableException.class)
                .hasMessageContaining("tests tarball unreadable");
    }

    @Test
    @DisplayName("per-component enabled builds schema_version 3 with distinct images per component and support component")
    void perComponentBuildsV3WithComponentSpecs() throws Exception {
        final CompositionPlan plan = CompositionPlan.of(
                List.of("api-a", "api-b", "web-ui"),
                List.of("api-a", "web-ui"),
                suites(),
                Map.of("api-a", "spring-boot"),
                Map.of("api-a", "backend/api-a", "web-ui", "."),
                Map.of("web-ui", List.of("api-a")));

        final ManifestInputs inputs = new ManifestInputs(42L, "java21-junit", "tests/generated", CONFIG_JSON,
                GradingProfileFixtures.TEST_IMAGE, null, Map.of("api-a", OTHER_SNAPSHOT));

        final BuildGradingManifest useCase = useCase(inputs, id -> Optional.of(plan))
                .withPerComponentGrading(true, 4);

        final GradingManifest manifest = useCase.build(42L);

        assertThat(manifest.schemaVersion()).isEqualTo(3);
        assertThat(manifest.runner()).isNull();
        assertThat(manifest.composition()).isNull();
        assertThat(manifest.components()).hasSize(3);

        final ManifestComponentSpec apiA = manifest.components().get(0);
        assertThat(apiA.componentId()).isEqualTo("api-a");
        assertThat(apiA.sourceRoot()).isEqualTo("backend/api-a");
        assertThat(apiA.testsRoot()).isEqualTo("tests/components/api-a");
        assertThat(apiA.dependsOn()).isEmpty();
        assertThat(apiA.runner()).isNotNull();
        assertThat(apiA.runner().image()).isEqualTo(OTHER_IMAGE);
        assertThat(apiA.runner().kind()).isEqualTo(RunnerKind.JAVA_WEB);
        assertThat(apiA.runner().limits().timeoutSec()).isEqualTo(60);
        assertThat(apiA.runner().limits().memoryMb()).isEqualTo(1024);

        final ManifestComponentSpec apiB = manifest.components().get(1);
        assertThat(apiB.componentId()).isEqualTo("api-b");
        assertThat(apiB.sourceRoot()).isNull();
        assertThat(apiB.testsRoot()).isNull();
        assertThat(apiB.dependsOn()).isNull();
        assertThat(apiB.runner()).isNull();

        final ManifestComponentSpec webUi = manifest.components().get(2);
        assertThat(webUi.componentId()).isEqualTo("web-ui");
        assertThat(webUi.sourceRoot()).isEqualTo(".");
        assertThat(webUi.testsRoot()).isEqualTo("tests/components/web-ui");
        assertThat(webUi.dependsOn()).containsExactly("api-a");
        assertThat(webUi.runner()).isNotNull();
        assertThat(webUi.runner().image()).isEqualTo(GradingProfileFixtures.TEST_IMAGE);
        assertThat(webUi.runner().kind()).isEqualTo(RunnerKind.JUNIT);
        assertThat(webUi.runner().limits().timeoutSec()).isEqualTo(120);
        assertThat(webUi.runner().limits().memoryMb()).isEqualTo(1024);
    }

    @Test
    @DisplayName("a v3 job grades a spring boot backend as java_web and a javascript frontend as vitest")
    void perComponentBuildsV3WithJavaWebBackendAndVitestFrontend() {
        final String vitestImage = "ghcr.io/test/node22-vitest@sha256:" + "e".repeat(64);
        final ToolSnapshot vitestSnapshot = new ToolSnapshot(vitestImage, "1.2.0",
                new BigDecimal("1.00"), 256, 60, 512, 60, 512, "VITEST");
        final CompositionPlan plan = CompositionPlan.of(
                List.of("api-a", "web-ui"),
                List.of("api-a", "web-ui"),
                suites(),
                Map.of("api-a", "spring-boot", "web-ui", "javascript-frontend"),
                Map.of("api-a", "backend", "web-ui", "frontend"),
                Map.of("web-ui", List.of("api-a")));
        final ManifestInputs inputs = new ManifestInputs(42L, "java21-junit", "tests/generated", CONFIG_JSON,
                GradingProfileFixtures.TEST_IMAGE, null,
                Map.of("api-a", OTHER_SNAPSHOT, "web-ui", vitestSnapshot));

        final GradingManifest manifest = useCase(inputs, id -> Optional.of(plan)).withPerComponentGrading(true, 4)
                .build(42L);

        assertThat(manifest.schemaVersion()).isEqualTo(3);
        assertThat(manifest.components()).extracting(ManifestComponentSpec::componentId)
                .containsExactly("api-a", "web-ui");
        assertThat(manifest.components().get(0).runner().kind()).isEqualTo(RunnerKind.JAVA_WEB);
        assertThat(manifest.components().get(0).runner().image()).isEqualTo(OTHER_IMAGE);
        final ManifestComponentSpec web = manifest.components().get(1);
        assertThat(web.runner().kind()).isEqualTo(RunnerKind.VITEST);
        assertThat(web.runner().image()).isEqualTo(vitestImage);
        assertThat(web.sourceRoot()).isEqualTo("frontend");
        assertThat(web.testsRoot()).isEqualTo("tests/components/web-ui");
        assertThat(web.runner().limits().memoryMb()).isEqualTo(512);
    }

    @Test
    @DisplayName("support component declared but not selected has only component_id")
    void supportComponentHasOnlyComponentId() {
        final Map<String, String> suites = Map.of("ui-smoke", "web-ui");
        final CompositionPlan plan = CompositionPlan.of(
                List.of("support-db", "web-ui"),
                List.of("web-ui"),
                suites,
                Map.of(),
                Map.of("web-ui", "."),
                Map.of());

        final ManifestInputs inputs = new ManifestInputs(42L, "java21-junit", "tests/generated", configJson(suites),
                GradingProfileFixtures.TEST_IMAGE, null, Map.of());

        final BuildGradingManifest useCase = useCase(inputs, id -> Optional.of(plan))
                .withPerComponentGrading(true, 4);

        final GradingManifest manifest = useCase.build(42L);

        final ManifestComponentSpec support = manifest.components().stream()
                .filter(c -> "support-db".equals(c.componentId()))
                .findFirst()
                .orElseThrow();

        assertThat(support.sourceRoot()).isNull();
        assertThat(support.testsRoot()).isNull();
        assertThat(support.dependsOn()).isNull();
        assertThat(support.runner()).isNull();
    }

    @Test
    @DisplayName("source_root and depends_on match the plan, and tests_root follows tests/components/<id>")
    void sourceRootDependsOnAndTestsRootMatchConventions() {
        final Map<String, String> suites = Map.of("a-basic", "comp-1");
        final CompositionPlan plan = CompositionPlan.of(
                List.of("comp-1"),
                List.of("comp-1"),
                suites,
                Map.of(),
                Map.of("comp-1", "src/custom/comp-1"),
                Map.of());

        final ManifestInputs inputs = new ManifestInputs(42L, "java21-junit", "tests/generated", configJson(suites),
                GradingProfileFixtures.TEST_IMAGE, null, Map.of());

        final BuildGradingManifest useCase = useCase(inputs, id -> Optional.of(plan))
                .withPerComponentGrading(true, 4);

        final GradingManifest manifest = useCase.build(42L);
        final ManifestComponentSpec spec = manifest.components().get(0);

        assertThat(spec.sourceRoot()).isEqualTo("src/custom/comp-1");
        assertThat(spec.testsRoot()).isEqualTo("tests/components/comp-1");
        assertThat(spec.dependsOn()).isEmpty();
    }

    @Test
    @DisplayName("a composition job with per-component disabled keeps schema_version 2")
    void compositionJobWithPerComponentDisabledKeepsV2() {
        final BuildGradingManifest useCase = useCase(id -> Optional.of(PLAN))
                .withPerComponentGrading(false, 4);

        final GradingManifest manifest = useCase.build(42L);

        assertThat(manifest.schemaVersion()).isEqualTo(2);
        assertThat(manifest.runner()).isNotNull();
        assertThat(manifest.composition()).isNotNull();
        assertThat(manifest.components()).isNull();
    }

    @Test
    @DisplayName("missing frozen tool snapshot for a component with its own stack throws ManifestUnavailableException")
    void missingFrozenToolSnapshotThrowsManifestUnavailableException() {
        final CompositionPlan plan = CompositionPlan.of(
                List.of("api-a", "web-ui"),
                List.of("api-a", "web-ui"),
                suites(),
                Map.of("api-a", "spring-boot"),
                Map.of("api-a", "backend/api-a", "web-ui", "."),
                Map.of());

        final ManifestInputs inputs = new ManifestInputs(42L, "java21-junit", "tests/generated", CONFIG_JSON,
                GradingProfileFixtures.TEST_IMAGE, null, Map.of());

        final BuildGradingManifest useCase = useCase(inputs, id -> Optional.of(plan))
                .withPerComponentGrading(true, 4);

        assertThatThrownBy(() -> useCase.build(42L))
                .isInstanceOf(ManifestUnavailableException.class)
                .hasMessageContaining("missing frozen tool snapshot for component 'api-a'");
    }

    @Test
    @DisplayName("a v2 job whose selected component lives in a folder carries that source_root on the wire")
    void v2JobCarriesTheSharedSourceRootOfItsSelectedComponents() throws Exception {
        final Map<String, String> suites = Map.of("a-basic", "api");
        final CompositionPlan plan = CompositionPlan.of(List.of("api", "web"), List.of("api"), suites, Map.of(),
                Map.of("api", "components/api", "web", "frontend"), Map.of());
        final ManifestInputs inputs = new ManifestInputs(42L, "java21-junit", "tests/generated", configJson(suites),
                GradingProfileFixtures.TEST_IMAGE, null, Map.of());

        final GradingManifest manifest = useCase(inputs, id -> Optional.of(plan)).build(42L);

        assertThat(manifest.schemaVersion()).isEqualTo(2);
        assertThat(manifest.composition().sourceRoot()).isEqualTo("components/api");
        final String wire = new ObjectMapper().writeValueAsString(GradingManifestResponse.from(manifest));
        assertThat(wire).contains("{\"component_id\":\"api\",\"source_root\":\"components/api\"}")
                .contains("{\"component_id\":\"web\"}");
    }

    @Test
    @DisplayName("a v2 job graded from the repository root keeps the manifest without any source_root")
    void v2JobAtTheRepositoryRootHasNoSourceRoot() throws Exception {
        final GradingManifest manifest = useCase(id -> Optional.of(PLAN)).build(42L);

        assertThat(manifest.composition().sourceRoot()).isNull();
        assertThat(new ObjectMapper().writeValueAsString(GradingManifestResponse.from(manifest)))
                .doesNotContain("source_root");
    }

    @Test
    @DisplayName("a v2 job whose selected components declare different source roots is unavailable")
    void v2JobWithDivergingSourceRootsIsUnavailable() {
        final CompositionPlan plan = CompositionPlan.of(List.of("api-a", "api-b", "web-ui"),
                List.of("api-a", "web-ui"), suites(), Map.of(), Map.of("api-a", "backend/api-a"), Map.of());

        assertThatThrownBy(() -> useCase(id -> Optional.of(plan)).build(42L))
                .isInstanceOf(ManifestUnavailableException.class)
                .hasMessageContaining("SOURCE_ROOTS_DIVERGE");
    }

    @Test
    @DisplayName("component with different profile uses own limits when grading.yml has no limits")
    void componentWithDifferentProfileUsesOwnLimitsWhenYmlHasNoLimits() {
        final CompositionPlan plan = CompositionPlan.of(
                List.of("api-a", "web-ui"),
                List.of("api-a", "web-ui"),
                suites(),
                Map.of("api-a", "spring-boot"),
                Map.of("api-a", "backend/api-a", "web-ui", "."),
                Map.of());

        // job profile has 120s / 1024mb (JAVA21_DEFAULT)
        // api-a snapshot has 60s / 512mb
        final ToolSnapshot apiASnapshot = new ToolSnapshot(OTHER_IMAGE, "1.0",
                new BigDecimal("2.00"), 512, 60, 512, 60, 512, "JAVA");
        final ManifestInputs inputs = new ManifestInputs(42L, "java21-junit", "tests/generated", CONFIG_JSON,
                GradingProfileFixtures.TEST_IMAGE, null, Map.of("api-a", apiASnapshot));

        final BuildGradingManifest useCase = useCase(inputs, id -> Optional.of(plan))
                .withPerComponentGrading(true, 4);

        final GradingManifest manifest = useCase.build(42L);

        final ManifestComponentSpec apiA = manifest.components().get(0);
        assertThat(apiA.componentId()).isEqualTo("api-a");
        assertThat(apiA.runner().limits().timeoutSec()).isEqualTo(60);
        assertThat(apiA.runner().limits().memoryMb()).isEqualTo(512);

        final ManifestComponentSpec webUi = manifest.components().get(1);
        assertThat(webUi.componentId()).isEqualTo("web-ui");
        assertThat(webUi.runner().limits().timeoutSec()).isEqualTo(120);
        assertThat(webUi.runner().limits().memoryMb()).isEqualTo(1024);
    }

    @Test
    @DisplayName("grading.yml limits override both job and component defaults")
    void gradingYmlLimitsOverrideBothJobAndComponentDefaults() {
        final CompositionPlan plan = CompositionPlan.of(
                List.of("api-a", "web-ui"),
                List.of("api-a", "web-ui"),
                suites(),
                Map.of("api-a", "spring-boot"),
                Map.of("api-a", "backend/api-a", "web-ui", "."),
                Map.of());

        final String configWithLimits = "{\"schemaVersion\":1,\"profile\":\"java21-junit\","
                + "\"limits\":{\"timeoutSec\":30,\"memoryMb\":768},"
                + "\"suites\":["
                + "{\"id\":\"a-basic\",\"name\":\"A\",\"points\":60,\"select\":{\"classes\":[\"ej4.ABasic\"]},"
                + "\"scoring\":\"proportional\"},"
                + "{\"id\":\"ui-smoke\",\"name\":\"UI\",\"points\":40,\"select\":{\"classes\":[\"ej4.UiSmoke\"]},"
                + "\"scoring\":\"proportional\"}],"
                + "\"suite_to_component\":{\"a-basic\":\"api-a\",\"ui-smoke\":\"web-ui\"}}";

        final ToolSnapshot apiASnapshot = new ToolSnapshot(OTHER_IMAGE, "1.0",
                new BigDecimal("2.00"), 512, 60, 512, 60, 1024, "JAVA");
        final ManifestInputs inputs = new ManifestInputs(42L, "java21-junit", "tests/generated", configWithLimits,
                GradingProfileFixtures.TEST_IMAGE, null, Map.of("api-a", apiASnapshot));

        final BuildGradingManifest useCase = useCase(inputs, id -> Optional.of(plan))
                .withPerComponentGrading(true, 4);

        final GradingManifest manifest = useCase.build(42L);

        final ManifestComponentSpec apiA = manifest.components().get(0);
        assertThat(apiA.componentId()).isEqualTo("api-a");
        assertThat(apiA.runner().limits().timeoutSec()).isEqualTo(30);
        assertThat(apiA.runner().limits().memoryMb()).isEqualTo(768);

        final ManifestComponentSpec webUi = manifest.components().get(1);
        assertThat(webUi.componentId()).isEqualTo("web-ui");
        assertThat(webUi.runner().limits().timeoutSec()).isEqualTo(30);
        assertThat(webUi.runner().limits().memoryMb()).isEqualTo(768);
    }

    @Test
    @DisplayName("grading.yml override is bounded by the component's own maximum, not the job profile's")
    void gradingYmlOverrideIsBoundedByTheComponentsOwnMaximum() {
        final CompositionPlan plan = CompositionPlan.of(
                List.of("api-a", "web-ui"),
                List.of("api-a", "web-ui"),
                suites(),
                Map.of("api-a", "spring-boot"),
                Map.of("api-a", "backend/api-a", "web-ui", "."),
                Map.of());

        // The override below (200s / 2048mb) is within the JOB profile's own maximum (JAVA21_DEFAULT), which is
        // why accept-time validation (GradingLimits, outside this use case) lets it through. api-a's own catalog
        // profile allows at most 90s / 600mb: the override must not exceed that for api-a specifically.
        final String configWithLimits = "{\"schemaVersion\":1,\"profile\":\"java21-junit\","
                + "\"limits\":{\"timeoutSec\":200,\"memoryMb\":2048},"
                + "\"suites\":["
                + "{\"id\":\"a-basic\",\"name\":\"A\",\"points\":60,\"select\":{\"classes\":[\"ej4.ABasic\"]},"
                + "\"scoring\":\"proportional\"},"
                + "{\"id\":\"ui-smoke\",\"name\":\"UI\",\"points\":40,\"select\":{\"classes\":[\"ej4.UiSmoke\"]},"
                + "\"scoring\":\"proportional\"}],"
                + "\"suite_to_component\":{\"a-basic\":\"api-a\",\"ui-smoke\":\"web-ui\"}}";

        final ToolSnapshot apiASnapshot = new ToolSnapshot(OTHER_IMAGE, "1.0",
                new BigDecimal("2.00"), 512, 60, 512, 90, 600, "JAVA");
        final ManifestInputs inputs = new ManifestInputs(42L, "java21-junit", "tests/generated", configWithLimits,
                GradingProfileFixtures.TEST_IMAGE, null, Map.of("api-a", apiASnapshot));

        final BuildGradingManifest useCase = useCase(inputs, id -> Optional.of(plan))
                .withPerComponentGrading(true, 4);

        final GradingManifest manifest = useCase.build(42L);

        final ManifestComponentSpec apiA = manifest.components().get(0);
        assertThat(apiA.componentId()).isEqualTo("api-a");
        assertThat(apiA.runner().limits().timeoutSec()).isEqualTo(90);
        assertThat(apiA.runner().limits().memoryMb()).isEqualTo(600);

        final ManifestComponentSpec webUi = manifest.components().get(1);
        assertThat(webUi.componentId()).isEqualTo("web-ui");
        assertThat(webUi.runner().limits().timeoutSec()).isEqualTo(200);
        assertThat(webUi.runner().limits().memoryMb()).isEqualTo(2048);
    }

    @Test
    @DisplayName("the pre-dispatch run budget equals the manifest's run_budget_sec, with and without a limits override")
    void preDispatchRunBudgetEqualsTheManifestRunBudget() {
        final CompositionPlan plan = CompositionPlan.of(
                List.of("api-a", "web-ui"),
                List.of("api-a", "web-ui"),
                suites(),
                Map.of("api-a", "spring-boot"),
                Map.of("api-a", "backend/api-a", "web-ui", "."),
                Map.of());
        final ToolSnapshot apiASnapshot = new ToolSnapshot(OTHER_IMAGE, "1.0",
                new BigDecimal("2.00"), 512, 60, 512, 90, 600, "JAVA");
        final int jobProfileDefaultSec = GradingProfileFixtures.JAVA21_DEFAULT.defaultTimeoutSec();
        final Map<String, ToolSnapshot> snapshots = Map.of("api-a", apiASnapshot);
        final Map<String, GradingLimits> overrides = new LinkedHashMap<>();
        overrides.put(CONFIG_JSON, null);
        overrides.put(withLimits(30, 768), new GradingLimits(30, 768));
        // 200s is within the job profile's maximum but above api-a's own 90s, so the manifest caps it there.
        overrides.put(withLimits(200, 2048), new GradingLimits(200, 2048));

        for (final Map.Entry<String, GradingLimits> entry : overrides.entrySet()) {
            final ManifestInputs inputs = new ManifestInputs(42L, "java21-junit", "tests/generated", entry.getKey(),
                    GradingProfileFixtures.TEST_IMAGE, null, snapshots);
            final GradingManifest manifest = useCase(inputs, id -> Optional.of(plan))
                    .withPerComponentGrading(true, 4).build(42L);

            assertThat(ComponentRunBudget.of(plan, entry.getValue(), jobProfileDefaultSec, snapshots))
                    .isEqualTo(manifest.runBudgetSeconds())
                    .isNotNull();
        }
    }

    private static String withLimits(final int timeoutSec, final int memoryMb) {
        return CONFIG_JSON.replace("\"suites\"",
                "\"limits\":{\"timeoutSec\":" + timeoutSec + ",\"memoryMb\":" + memoryMb + "},\"suites\"");
    }

    @Test
    @DisplayName("a composition job without source_root falls back to schema_version 2 even when per-component is enabled")
    void compositionJobWithoutSourceRootFallsBackToV2() {
        final Logger logger = (Logger) LoggerFactory.getLogger(BuildGradingManifest.class);
        final Level previousLevel = logger.getLevel();
        logger.setLevel(Level.INFO);
        final ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);

        final GradingManifest manifest;
        try {
            final CompositionPlan planWithoutSourceRoots = CompositionPlan.of(
                    List.of("api-a", "api-b", "web-ui"),
                    List.of("api-a", "web-ui"),
                    suites());

            final BuildGradingManifest useCase = useCase(id -> Optional.of(planWithoutSourceRoots))
                    .withPerComponentGrading(true, 4);

            manifest = useCase.build(42L);
        } finally {
            logger.detachAppender(appender);
            logger.setLevel(previousLevel);
        }

        assertThat(manifest.schemaVersion()).isEqualTo(2);
        assertThat(manifest.runner()).isNotNull();
        assertThat(manifest.composition()).isNotNull();
        assertThat(manifest.components()).isNull();
        assertThat(appender.list).anySatisfy(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.INFO);
            assertThat(event.getFormattedMessage())
                    .contains("Job 42 retained schema_version 2: selected component(s) [api-a, web-ui] did not declare source_root");
        });
    }

    @Test
    @DisplayName("a composition job with only some components declaring source_root falls back to schema_version 2")
    void compositionJobWithPartialSourceRootsFallsBackToV2() {
        final Logger logger = (Logger) LoggerFactory.getLogger(BuildGradingManifest.class);
        final Level previousLevel = logger.getLevel();
        logger.setLevel(Level.INFO);
        final ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);

        final GradingManifest manifest;
        try {
            final CompositionPlan planWithPartialSourceRoots = CompositionPlan.of(
                    List.of("api-a", "api-b", "web-ui"),
                    List.of("api-a", "web-ui"),
                    suites(),
                    Map.of(),
                    Map.of("api-a", "."),
                    Map.of());

            final BuildGradingManifest useCase = useCase(id -> Optional.of(planWithPartialSourceRoots))
                    .withPerComponentGrading(true, 4);

            manifest = useCase.build(42L);
        } finally {
            logger.detachAppender(appender);
            logger.setLevel(previousLevel);
        }

        assertThat(manifest.schemaVersion()).isEqualTo(2);
        assertThat(manifest.runner()).isNotNull();
        assertThat(manifest.composition()).isNotNull();
        assertThat(manifest.components()).isNull();
        assertThat(appender.list).anySatisfy(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.INFO);
            assertThat(event.getFormattedMessage())
                    .contains("Job 42 retained schema_version 2: selected component(s) [web-ui] did not declare source_root");
        });
    }
}
