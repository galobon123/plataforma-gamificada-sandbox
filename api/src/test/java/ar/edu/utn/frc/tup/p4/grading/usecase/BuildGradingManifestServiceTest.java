package ar.edu.utn.frc.tup.p4.grading.usecase;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.p4.grading.GradingProfileFixtures;
import ar.edu.utn.frc.tup.p4.grading.adapter.JacksonManifestWireSize;
import ar.edu.utn.frc.tup.p4.grading.adapter.controller.GradingManifestResponse;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.CompositionPlan;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.GradingManifest;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestInputs;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestUnavailableException;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.RunnerKind;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingProfileCatalog;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.ToolSnapshot;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The manifest of a job whose evaluated component declared a service stack carries the web runner kind; the same job
 * without the declaration, and every console job, is byte for byte what it was.
 */
class BuildGradingManifestServiceTest {

    private static final String IMAGE = "ghcr.io/test/runner@sha256:" + "c".repeat(64);

    private static final String CONFIG = "{\"schemaVersion\":1,\"profile\":\"PROFILE\",\"suites\":["
            + "{\"id\":\"api-suite\",\"name\":\"Api\",\"points\":100,\"select\":{\"classes\":[\"Api.Tests\"]},"
            + "\"scoring\":\"proportional\"}],\"suite_to_component\":{\"api-suite\":\"api\"}}";

    private static BuildGradingManifest useCase(final String profileId, final String selectorSyntax,
                                                final CompositionPlan plan) {
        final ToolSnapshot snapshot = new ToolSnapshot(IMAGE, "1.0", new BigDecimal("1.00"), 128, 30, 512, 60, 1024,
                selectorSyntax);
        final ManifestInputs inputs = new ManifestInputs(42L, profileId, "tests",
                CONFIG.replace("PROFILE", profileId), IMAGE, snapshot);
        final GradingProfileCatalog catalog = GradingProfileFixtures.catalog();
        return new BuildGradingManifest(id -> Optional.of(inputs), GradingProfileFixtures.parser(catalog), catalog,
                new JacksonManifestWireSize(), 1_048_576, 10_485_760L, id -> Optional.ofNullable(plan));
    }

    private static CompositionPlan plan(final Map<String, String> stacks) {
        return CompositionPlan.of(List.of("api"), List.of("api"), Map.of("api-suite", "api"), stacks);
    }

    private static String wire(final GradingManifest manifest) throws Exception {
        return new ObjectMapper().writeValueAsString(GradingManifestResponse.from(manifest));
    }

    @Test
    @DisplayName("an ASP.NET service stack on the dotnet profile emits runner.kind dotnet_web")
    void aspnetStackEmitsDotnetWeb() throws Exception {
        final GradingManifest manifest = useCase("dotnet10-mstest", "DOTNET",
                plan(Map.of("api", "aspnet-core-efcore-sqlite"))).build(42L);

        assertThat(manifest.runner().kind()).isEqualTo(RunnerKind.DOTNET_WEB);
        assertThat(wire(manifest)).contains("\"kind\":\"dotnet_web\"").contains("\"schema_version\":2");
    }

    @Test
    @DisplayName("a Spring Boot stack on the java profile emits runner.kind java_web")
    void springStackEmitsJavaWeb() throws Exception {
        final GradingManifest manifest = useCase("java21-spring", "JAVA", plan(Map.of("api", "spring-boot")))
                .build(42L);

        assertThat(manifest.runner().kind()).isEqualTo(RunnerKind.JAVA_WEB);
        assertThat(wire(manifest)).contains("\"kind\":\"java_web\"");
    }

    @Test
    @DisplayName("without a declared stack the manifest is identical to the one built before")
    void noStackKeepsTheKindAndTheWire() throws Exception {
        final GradingManifest dotnet = useCase("dotnet10-mstest", "DOTNET", plan(Map.of())).build(42L);
        final GradingManifest java = useCase("java21-junit", "JAVA", plan(Map.of())).build(42L);
        final GradingManifest consoleStack = useCase("dotnet10-mstest", "DOTNET",
                plan(Map.of("api", "csharp-console"))).build(42L);

        assertThat(dotnet.runner().kind()).isEqualTo(RunnerKind.DOTNET);
        assertThat(wire(dotnet)).contains("\"kind\":\"dotnet\"").doesNotContain("_web");
        assertThat(java.runner().kind()).isEqualTo(RunnerKind.JUNIT);
        assertThat(wire(java)).doesNotContain("\"kind\"");
        assertThat(wire(consoleStack)).isEqualTo(wire(dotnet));
    }


    @Test
    @DisplayName("a plan source that refuses stacks without composition makes the manifest unavailable")
    void stacksWithoutCompositionMakeTheManifestUnavailable() {
        final ToolSnapshot snapshot = new ToolSnapshot(IMAGE, "1.0", new BigDecimal("1.00"), 128, 30, 512, 60, 1024,
                "DOTNET");
        final ManifestInputs inputs = new ManifestInputs(42L, "dotnet10-mstest", "tests",
                CONFIG.replace("PROFILE", "dotnet10-mstest"), IMAGE, snapshot);
        final GradingProfileCatalog catalog = GradingProfileFixtures.catalog();
        final BuildGradingManifest useCase = new BuildGradingManifest(id -> Optional.of(inputs),
                GradingProfileFixtures.parser(catalog), catalog, new JacksonManifestWireSize(), 1_048_576,
                10_485_760L, id -> {
                    throw new ar.edu.utn.frc.tup.p4.grading.domain.composition.InvalidCompositionPlanException(
                            ar.edu.utn.frc.tup.p4.grading.domain.composition.PlanViolation.COMPOSITION_REQUIRED);
                });

        assertThatThrownBy(() -> useCase.build(42L)).isInstanceOf(ManifestUnavailableException.class)
                .hasMessageContaining("COMPOSITION_REQUIRED");
    }
    @Test
    @DisplayName("a stack of another profile makes the manifest unavailable, never a console job")
    void stackOfAnotherProfileIsUnavailable() {
        assertThatThrownBy(() -> useCase("java21-junit", "JAVA", plan(Map.of("api", "aspnet-core"))).build(42L))
                .isInstanceOf(ManifestUnavailableException.class)
                .hasMessageContaining("STACK_PROFILE_MISMATCH");
    }

    @Test
    @DisplayName("a service stack on a profile of a runner that cannot serve it is unavailable")
    void unsupportedProfileKindIsUnavailable() {
        assertThatThrownBy(() -> useCase("dotnet10-mstest", "VITEST", plan(Map.of("api", "aspnet-core"))).build(42L))
                .isInstanceOf(ManifestUnavailableException.class)
                .hasMessageContaining("SERVICE_STACK_UNAVAILABLE");
    }
}
