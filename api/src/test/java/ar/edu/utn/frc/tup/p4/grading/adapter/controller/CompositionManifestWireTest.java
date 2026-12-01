package ar.edu.utn.frc.tup.p4.grading.adapter.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.p4.grading.domain.composition.InvalidCompositionPlanException;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.PlanViolation;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.GradingManifest;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestComposition;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestLimits;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestMaterial;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestSuite;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.RunnerSpec;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class CompositionManifestWireTest {

    private final JsonMapper http = JsonMapper.builder().build();

    private static GradingManifest manifest(final ManifestComposition composition,
                                            final List<ManifestSuite> suites) {
        return new GradingManifest("42",
                new RunnerSpec("ghcr.io/test/runner@sha256:" + "a".repeat(64),
                        new ManifestLimits(new BigDecimal("2"), 1024, 512, 120, 1_048_576, 10_485_760L)),
                new ManifestMaterial("/grading-jobs/42/source.tar", "/grading-jobs/42/tests.tar", "tests"),
                suites, "/grading-jobs/42/result", composition, null);
    }

    private static ManifestSuite suite(final String id, final String component) {
        return new ManifestSuite(id, List.of("t.T"), null, 60, component);
    }

    private static ManifestComposition composition() {
        return new ManifestComposition(List.of("api-a", "db-support"), List.of("api-a"));
    }

    @Test
    void compositionManifestIsVersion2WithComponentsSelectionAndSuiteComponent() {
        final JsonNode json = http.valueToTree(GradingManifestResponse.from(
                manifest(composition(), List.of(suite("api-basic", "api-a")))));

        assertThat(json.get("schema_version").asInt()).isEqualTo(2);
        assertThat(json.get("components").get(1).get("component_id").asString()).isEqualTo("db-support");
        assertThat(json.get("selected_components").get(0).asString()).isEqualTo("api-a");
        assertThat(json.get("suites").get(0).get("component_id").asString()).isEqualTo("api-a");
    }

    @Test
    void compositionWireNeverCarriesPointsOrWeights() {
        final String wire = http.writeValueAsString(GradingManifestResponse.from(
                manifest(composition(), List.of(suite("api-basic", "api-a")))));

        assertThat(wire).doesNotContain("points").doesNotContain("weight").doesNotContain("scoring");
    }

    @Test
    void v1ManifestHasNoCompositionKeys() {
        final JsonNode json = http.valueToTree(GradingManifestResponse.from(
                manifest(null, List.of(new ManifestSuite("basic", List.of("t.T"), null, 60)))));

        assertThat(json.get("schema_version").asInt()).isEqualTo(1);
        assertThat(json.has("components")).isFalse();
        assertThat(json.has("selected_components")).isFalse();
        assertThat(json.get("suites").get(0).has("component_id")).isFalse();
    }

    @Test
    void v1ManifestRefusesASuiteComponent() {
        assertThatThrownBy(() -> manifest(null, List.of(suite("basic", "api-a"))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("needs a composition");
    }

    @Test
    void compositionManifestRefusesAnUntaggedSuite() {
        assertThatThrownBy(() -> manifest(composition(), List.of(suite("api-basic", null))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("component_id is required");
    }

    @Test
    void compositionManifestRefusesASuiteOnASupportComponent() {
        assertThatThrownBy(() -> manifest(composition(),
                List.of(suite("api-basic", "api-a"), suite("db-basic", "db-support"))))
                .isInstanceOf(InvalidCompositionPlanException.class)
                .satisfies(e -> assertThat(((InvalidCompositionPlanException) e).violation())
                        .isEqualTo(PlanViolation.SUPPORT_COMPONENT_HAS_SUITE));
    }

    @Test
    void compositionManifestRefusesAnUnknownSuiteComponent() {
        assertThatThrownBy(() -> manifest(composition(), List.of(suite("api-basic", "ghost-comp"))))
                .isInstanceOf(InvalidCompositionPlanException.class);
    }

    @Test
    void compositionManifestAllowsASelectedComponentWithoutSuite() {
        final ManifestComposition both = new ManifestComposition(List.of("api-a", "web-b"),
                List.of("api-a", "web-b"));

        final GradingManifest manifest = manifest(both, List.of(suite("api-basic", "api-a")));
        assertThat(manifest.composition()).isEqualTo(both);
    }
}
