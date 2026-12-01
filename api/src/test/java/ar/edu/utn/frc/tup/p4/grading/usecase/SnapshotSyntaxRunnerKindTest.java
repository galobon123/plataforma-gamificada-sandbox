package ar.edu.utn.frc.tup.p4.grading.usecase;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.p4.grading.GradingProfileFixtures;
import ar.edu.utn.frc.tup.p4.grading.adapter.JacksonManifestWireSize;
import ar.edu.utn.frc.tup.p4.grading.adapter.controller.GradingManifestResponse;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.GradingManifest;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestInputs;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.RunnerKind;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingProfileCatalog;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.ToolSnapshot;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.Optional;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/** Unknown or miscased selector syntax falls back to Java without a wire kind key. */
class SnapshotSyntaxRunnerKindTest {

    private static final ObjectMapper JSON = new ObjectMapper();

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

    private static GradingManifest build(final String profileId, final String yaml, final String syntax)
            throws Exception {
        final ToolSnapshot snapshot = new ToolSnapshot(GradingProfileFixtures.TEST_IMAGE, "1.0", new BigDecimal("1"),
                128, 30, 512, 60, 512, syntax);
        final ManifestInputs inputs = new ManifestInputs(7L, profileId, "template/tests/generated",
                JSON.writeValueAsString(new Yaml(new SafeConstructor(new LoaderOptions())).load(yaml)),
                GradingProfileFixtures.TEST_IMAGE, snapshot);
        final GradingProfileCatalog catalog = GradingProfileFixtures.catalog(GradingProfileFixtures.JAVA21_DEFAULT);
        return new BuildGradingManifest(id -> Optional.of(inputs), GradingProfileFixtures.parser(catalog), catalog,
                new JacksonManifestWireSize(), 1_048_576, 10_485_760L).build(7L);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "PYTHON", "dotnet", "vitest", "Dotnet", " DOTNET"})
    void anUnknownOrMiscasedSyntaxStaysAJavaManifestWithoutTheKey(final String syntax) throws Exception {
        final GradingManifest manifest = build("java21-junit", JAVA_YML, syntax);

        assertThat(manifest.runner().kind()).isEqualTo(RunnerKind.JUNIT);
        assertThat(JSON.valueToTree(GradingManifestResponse.from(manifest)).get("runner").has("kind")).isFalse();
    }
}
