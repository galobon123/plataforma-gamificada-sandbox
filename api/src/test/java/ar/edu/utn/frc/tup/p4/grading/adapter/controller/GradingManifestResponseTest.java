package ar.edu.utn.frc.tup.p4.grading.adapter.controller;

import ar.edu.utn.frc.tup.p4.grading.domain.manifest.GradingManifest;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestComponentSpec;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestComposition;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestLimits;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestMaterial;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestSuite;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.RunnerKind;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.RunnerSpec;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class GradingManifestResponseTest {

    /** The canonical example, the file the agent (HU-3.2) programs against. Tests run from {@code api/}. */
    private static final Path EXAMPLE = locateExample();

    private static Path locateExample() {
        final Path fromModule = Path.of("..", "odd", "manifests", "manifest-v1.example.json");
        return Files.exists(fromModule) ? fromModule : Path.of("odd", "manifests", "manifest-v1.example.json");
    }

    /** Jackson 3: the family Spring MVC uses to serve HTTP. */
    private final JsonMapper http = JsonMapper.builder().build();

    private static GradingManifest exampleManifest() {
        return new GradingManifest("42",
                new RunnerSpec("ghcr.io/lautarogperez/ms-sandbox-java21-runner@sha256:"
                        + "ebc3624fd58a40d7fb4a5d7b3f41eedd8cf4017e11ea2a5ec959efda2f93442d",
                        new ManifestLimits(new BigDecimal("2"), 1024, 512, 120, 1_048_576, 10_485_760L)),
                new ManifestMaterial("/grading-jobs/42/source.tar", "/grading-jobs/42/tests.tar",
                        "template/tests/generated"),
                List.of(new ManifestSuite("basicos", List.of("ej4.BasicTest"), null, 120),
                        new ManifestSuite("bordes", List.of("ej4.EdgeTest"), List.of("vacio", "negativo"), 120)),
                "/grading-jobs/42/result");
    }

    /**
     * Byte-for-byte on the canonical compact form: the example is parsed and re-written compact, so
     * its indentation does not matter but key order, key names, number forms and absent keys do.
     */
    @Test
    void serializesExactlyToTheCanonicalExample() throws Exception {
        final String expected = http.writeValueAsString(http.readTree(Files.readString(EXAMPLE)));

        final String actual = http.writeValueAsString(GradingManifestResponse.from(exampleManifest()));

        assertThat(actual).isEqualTo(expected);
    }

    @Test
    void methodsKeyIsAbsentNotNullWhenTheSuiteHasNone() {
        final JsonNode suites = http.valueToTree(GradingManifestResponse.from(exampleManifest())).get("suites");

        assertThat(suites.get(0).has("methods")).isFalse();
        assertThat(suites.get(1).has("methods")).isTrue();
    }

    @Test
    void neverEmitsServerOnlySuiteFields() {
        final JsonNode suite = http.valueToTree(GradingManifestResponse.from(exampleManifest())).get("suites").get(0);

        assertThat(suite.has("name")).isFalse();
        assertThat(suite.has("points")).isFalse();
        assertThat(suite.has("scoring")).isFalse();
    }

    @Test
    void v3ManifestSerializesWithoutNpeAndOmitsRootRunner() {
        final RunnerSpec selectedRunner = new RunnerSpec(
                "ghcr.io/test/custom-runner@sha256:" + "a".repeat(64),
                new ManifestLimits(new BigDecimal("1.5"), 512, 256, 90, 65536, 5_242_880L),
                RunnerKind.VITEST);
        final ManifestComponentSpec support = new ManifestComponentSpec("db-seed");
        final ManifestComponentSpec selected = new ManifestComponentSpec(
                "api-a", "src/api", "tests/components/api-a", List.of("db-seed"), selectedRunner);
        final ManifestSuite suite = new ManifestSuite("suite-1", List.of("pkg.TestOne"), null, 60, "api-a");

        final GradingManifest manifestV3 = new GradingManifest("42", null,
                new ManifestMaterial("/grading-jobs/42/source.tar", "/grading-jobs/42/tests.tar",
                        "template/tests/generated"),
                List.of(suite), "/grading-jobs/42/result", null, List.of(support, selected));

        final JsonNode json = http.valueToTree(GradingManifestResponse.from(manifestV3));

        assertThat(json.get("schema_version").asInt()).isEqualTo(3);
        assertThat(json.get("job_id").asString()).isEqualTo("42");
        assertThat(json.has("runner")).isFalse();
        assertThat(json.get("selected_components")).hasSize(1);
        assertThat(json.get("selected_components").get(0).asString()).isEqualTo("api-a");

        final JsonNode components = json.get("components");
        assertThat(components).hasSize(2);

        final JsonNode supportNode = components.get(0);
        assertThat(supportNode.get("component_id").asString()).isEqualTo("db-seed");
        assertThat(supportNode.has("source_root")).isFalse();
        assertThat(supportNode.has("tests_root")).isFalse();
        assertThat(supportNode.has("depends_on")).isFalse();
        assertThat(supportNode.has("runner")).isFalse();

        final JsonNode selectedNode = components.get(1);
        assertThat(selectedNode.get("component_id").asString()).isEqualTo("api-a");
        assertThat(selectedNode.get("source_root").asString()).isEqualTo("src/api");
        assertThat(selectedNode.get("tests_root").asString()).isEqualTo("tests/components/api-a");
        assertThat(selectedNode.get("depends_on").get(0).asString()).isEqualTo("db-seed");

        final JsonNode runnerNode = selectedNode.get("runner");
        assertThat(runnerNode).isNotNull();
        assertThat(runnerNode.get("image").asString()).isEqualTo(selectedRunner.image());
        assertThat(runnerNode.get("kind").asString()).isEqualTo("vitest");
        assertThat(runnerNode.get("limits").get("memory_mb").asInt()).isEqualTo(512);
        assertThat(runnerNode.get("limits").get("pids").asInt()).isEqualTo(256);
        assertThat(runnerNode.get("limits").get("timeout_sec").asInt()).isEqualTo(90);
        assertThat(runnerNode.get("limits").get("max_result_bytes").asInt()).isEqualTo(65536);
        assertThat(runnerNode.get("limits").get("max_tarball_bytes").asLong()).isEqualTo(5_242_880L);
    }

    @Test
    void v1ManifestStillSerializesWithoutComponentsOrSelectedComponents() {
        final JsonNode json = http.valueToTree(GradingManifestResponse.from(exampleManifest()));

        assertThat(json.get("schema_version").asInt()).isEqualTo(1);
        assertThat(json.has("runner")).isTrue();
        assertThat(json.has("components")).isFalse();
        assertThat(json.has("selected_components")).isFalse();
    }

    @Test
    void v2ManifestStillSerializesWithSimpleComponentIdsOnly() {
        final ManifestComposition composition = new ManifestComposition(
                List.of("support-db", "api-a"), List.of("api-a"));
        final ManifestSuite suite = new ManifestSuite("suite-1", List.of("pkg.TestOne"), null, 60, "api-a");
        final GradingManifest manifestV2 = new GradingManifest("42",
                new RunnerSpec("ghcr.io/test/runner@sha256:" + "b".repeat(64),
                        new ManifestLimits(new BigDecimal("2"), 1024, 512, 120, 1_048_576, 10_485_760L)),
                new ManifestMaterial("/grading-jobs/42/source.tar", "/grading-jobs/42/tests.tar",
                        "template/tests/generated"),
                List.of(suite), "/grading-jobs/42/result", composition, null);

        final JsonNode json = http.valueToTree(GradingManifestResponse.from(manifestV2));

        assertThat(json.get("schema_version").asInt()).isEqualTo(2);
        assertThat(json.has("runner")).isTrue();
        assertThat(json.get("selected_components").get(0).asString()).isEqualTo("api-a");

        final JsonNode components = json.get("components");
        assertThat(components).hasSize(2);
        for (JsonNode component : components) {
            assertThat(component.has("component_id")).isTrue();
            assertThat(component.has("source_root")).isFalse();
            assertThat(component.has("tests_root")).isFalse();
            assertThat(component.has("depends_on")).isFalse();
            assertThat(component.has("runner")).isFalse();
        }
    }
}
