package ar.edu.utn.frc.tup.p4.grading.usecase;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.p4.grading.GradingProfileFixtures;
import ar.edu.utn.frc.tup.p4.grading.adapter.JacksonManifestWireSize;
import ar.edu.utn.frc.tup.p4.grading.adapter.controller.GradingManifestResponse;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.GradingManifest;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestInputs;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestLimits;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestProfile;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.RunnerKind;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.RunnerSpec;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingProfileCatalog;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.ToolSnapshot;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/** A Vitest profile makes a manifest the agent runs behind the supervisor, and a Java profile changes nothing. */
class BuildGradingManifestVitestTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String VITEST_YML = """
            schemaVersion: 1
            profile: node22-vitest
            suites:
              - id: basics
                name: Basics
                points: 60
                select:
                  classes: [generated.test.js]
                scoring: proportional
              - id: edges
                name: Edges
                points: 40
                select:
                  classes: [other.test.js]
                  methods: ["math > adds", "math > nested > subtracts"]
                scoring: all_or_nothing
            """;

    private static final String JAVA_YML = """
            schemaVersion: 1
            profile: java21-junit
            suites:
              - id: basicos
                name: Basicos
                points: 100
                select:
                  classes: [ej4.BasicTest]
                scoring: proportional
            """;

    private static String configJson(final String yaml) throws Exception {
        return JSON.writeValueAsString(new Yaml(new SafeConstructor(new LoaderOptions())).load(yaml));
    }

    private static GradingManifest build(final String profileId, final String yaml) throws Exception {
        final GradingProfileCatalog catalog = GradingProfileFixtures.catalog(GradingProfileFixtures.JAVA21_DEFAULT,
                GradingProfileFixtures.NODE22_VITEST);
        final ManifestInputs inputs = new ManifestInputs(7L, profileId, "template/tests/generated", configJson(yaml));
        return new BuildGradingManifest(id -> Optional.of(inputs), GradingProfileFixtures.parser(catalog), catalog,
                new JacksonManifestWireSize(), 1_048_576, 10_485_760L).build(7L);
    }

    private static GradingManifest build(final ManifestInputs inputs) {
        final GradingProfileCatalog catalog = GradingProfileFixtures.catalog(GradingProfileFixtures.JAVA21_DEFAULT,
                GradingProfileFixtures.NODE22_VITEST);
        return new BuildGradingManifest(id -> Optional.of(inputs), GradingProfileFixtures.parser(catalog), catalog,
                new JacksonManifestWireSize(), 1_048_576, 10_485_760L).build(7L);
    }

    private static ManifestInputs snapshotted(final String profileId, final String yaml, final String syntax)
            throws Exception {
        final ToolSnapshot snapshot = new ToolSnapshot(GradingProfileFixtures.TEST_IMAGE, "1.0", new BigDecimal("2"),
                128, 60, 512, 120, 1024, syntax);
        return new ManifestInputs(7L, profileId, "template/tests/generated", configJson(yaml),
                GradingProfileFixtures.TEST_IMAGE, snapshot);
    }

    // The syntax of every runtime round-trips in TestRuntimeConformanceTest; this is the snapshot frozen before it.
    @Test
    void aSnapshotWithoutSyntaxStaysAJavaManifestWithoutTheKey() throws Exception {
        final GradingManifest manifest = build(snapshotted("java21-junit", JAVA_YML, null));
        final JsonNode wire = JSON.valueToTree(GradingManifestResponse.from(manifest));

        assertThat(manifest.runner().kind()).isEqualTo(RunnerKind.JUNIT);
        assertThat(wire.get("runner").has("kind")).isFalse();
    }

    @Test
    void aLegacyRowWithRunnerImageKeepsTheKindOfTheLiveProfile() throws Exception {
        final ManifestInputs legacy = new ManifestInputs(7L, "node22-vitest", "template/tests/generated",
                configJson(VITEST_YML), GradingProfileFixtures.NODE22_VITEST.image());

        assertThat(build(legacy).runner().kind()).isEqualTo(RunnerKind.VITEST);
    }

    @Test
    void aVitestProfileMakesAVitestManifestWithFilesAndNames() throws Exception {
        final GradingManifest manifest = build("node22-vitest", VITEST_YML);

        assertThat(manifest.runner().kind()).isEqualTo(RunnerKind.VITEST);
        assertThat(manifest.runner().image()).isEqualTo(GradingProfileFixtures.NODE22_VITEST.image());
        assertThat(manifest.suites()).hasSize(2);
        assertThat(manifest.suites().get(0).classes()).containsExactly("generated.test.js");
        assertThat(manifest.suites().get(1).methods()).containsExactly("math > adds", "math > nested > subtracts");
    }

    @Test
    void theWireManifestSaysVitestInRunnerKind() throws Exception {
        final JsonNode wire = JSON.valueToTree(GradingManifestResponse.from(build("node22-vitest", VITEST_YML)));

        assertThat(wire.get("runner").get("kind").asText()).isEqualTo("vitest");
        assertThat(wire.get("runner").get("image").asText()).contains("node22-vitest@sha256:");
        assertThat(wire.get("suites").get(0).get("classes").get(0).asText()).isEqualTo("generated.test.js");
    }

    @Test
    void aJavaManifestIsExactlyWhatItWasWithoutTheKey() throws Exception {
        final GradingManifest manifest = build("java21-junit", JAVA_YML);
        final JsonNode wire = JSON.valueToTree(GradingManifestResponse.from(manifest));

        assertThat(manifest.runner().kind()).isEqualTo(RunnerKind.JUNIT);
        assertThat(wire.get("runner").has("kind")).isFalse();
        assertThat(wire.get("runner").fieldNames()).toIterable().containsExactlyInAnyOrder("image", "limits");
    }

    @Test
    void theKindOfAProfileFollowsItsSelectorsAndDefaultsToJava() {
        assertThat(GradingProfileFixtures.NODE22_VITEST.runnerKind()).isEqualTo(RunnerKind.VITEST);
        assertThat(GradingProfileFixtures.NODE22_VITEST.toManifestProfile().kind()).isEqualTo(RunnerKind.VITEST);
        assertThat(GradingProfileFixtures.JAVA21_DEFAULT.runnerKind()).isEqualTo(RunnerKind.JUNIT);
    }

    @Test
    void theShortConstructorsKeepTheJavaKind() {
        final ManifestProfile profile = new ManifestProfile(GradingProfileFixtures.TEST_IMAGE, new BigDecimal("2"),
                128, 60, 512);
        final RunnerSpec runner = new RunnerSpec(GradingProfileFixtures.TEST_IMAGE,
                new ManifestLimits(new BigDecimal("2"), 512, 128, 60, 1_048_576, 10_485_760L));
        final GradingManifestResponse.RunnerResponse response = new GradingManifestResponse.RunnerResponse(
                GradingProfileFixtures.TEST_IMAGE, null);

        assertThat(profile.kind()).isEqualTo(RunnerKind.JUNIT);
        assertThat(runner.kind()).isEqualTo(RunnerKind.JUNIT);
        assertThat(response.kind()).isNull();
    }
}
