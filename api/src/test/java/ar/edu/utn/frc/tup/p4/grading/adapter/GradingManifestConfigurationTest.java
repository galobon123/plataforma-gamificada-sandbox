package ar.edu.utn.frc.tup.p4.grading.adapter;

import ar.edu.utn.frc.tup.p4.grading.GradingProfileFixtures;
import ar.edu.utn.frc.tup.p4.grading.adapter.github.GitHubProperties;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.CompositionPlanSource;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingConfigParser;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestInputs;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingManifestSource;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingProfileCatalog;
import ar.edu.utn.frc.tup.p4.grading.usecase.BuildGradingManifest;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class GradingManifestConfigurationTest {

    private static final String IMAGE = "ghcr.io/test/runner@sha256:" + "a".repeat(64);
    private static final String YML_JSON = "{\"schemaVersion\":1,\"profile\":\"java21-junit\",\"image\":\"" + IMAGE
            + "\",\"suites\":[{\"id\":\"s1\",\"name\":\"S1\",\"points\":100,"
            + "\"select\":{\"classes\":[\"Test1\"]},\"scoring\":\"proportional\"}]}";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(GradingManifestConfiguration.class)
            .withBean(GradingProfileCatalog.class, GradingProfileFixtures::catalog)
            .withBean(GradingConfigParser.class, GradingProfileFixtures::parser)
            .withBean(CompositionPlanSource.class, () -> id -> Optional.empty())
            .withBean(GradingManifestSource.class, () -> id -> id == 42L
                    ? Optional.of(new ManifestInputs(id, "java21-junit", "tests", YML_JSON))
                    : Optional.empty());

    @Test
    void validConfigurationBuildsTheUseCaseWithTheDefaultResultBytes() {
        runner.run(ctx -> {
            assertThat(ctx).hasNotFailed().hasSingleBean(BuildGradingManifest.class);
            assertThat(ctx.getBean(GradingManifestProperties.class).maxResultBytes()).isEqualTo(1_048_576);
        });
    }

    @Test
    void maxResultBytesOutOfRangeStopsTheContext() {
        runner.withPropertyValues("app.grading.max-result-bytes=4095")
                .run(ctx -> assertThat(ctx).getFailure().hasStackTraceContaining("app.grading.max-result-bytes"));
        runner.withPropertyValues("app.grading.max-result-bytes=2097153")
                .run(ctx -> assertThat(ctx).getFailure().hasStackTraceContaining("app.grading.max-result-bytes"));
    }

    @Test
    void maxResultBytesEdgesAreAccepted() {
        runner.withPropertyValues("app.grading.max-result-bytes=4096").run(ctx -> assertThat(ctx).hasNotFailed());
        runner.withPropertyValues("app.grading.max-result-bytes=2097152").run(ctx -> assertThat(ctx).hasNotFailed());
    }

    @Test
    void validConfigurationBuildsTheUseCaseWithTheDefaultTarballBytes() {
        runner.run(ctx -> {
            final BuildGradingManifest build = ctx.getBean(BuildGradingManifest.class);
            assertThat(build.build(42L).runner().limits().maxTarballBytes())
                    .isEqualTo(GradingManifestConfiguration.DEFAULT_MAX_TARBALL_BYTES);
        });
    }

    @Test
    void customPropertyOverridesTheDefaultTarballBytes() {
        runner.withPropertyValues("app.github.max-tarball-bytes=20971520")
                .run(ctx -> {
                    final BuildGradingManifest build = ctx.getBean(BuildGradingManifest.class);
                    assertThat(build.build(42L).runner().limits().maxTarballBytes())
                            .isEqualTo(20_971_520L);
                });
    }

    @Test
    void gitHubPropertiesBeanOverridesTheTarballBytes() {
        final GitHubProperties props = new GitHubProperties("token", "https://api.github.com", false,
                15_728_640L, 10_000L, 3, 1000L, 2.0, 30_000L);
        runner.withBean(GitHubProperties.class, () -> props)
                .run(ctx -> {
                    final BuildGradingManifest build = ctx.getBean(BuildGradingManifest.class);
                    assertThat(build.build(42L).runner().limits().maxTarballBytes())
                            .isEqualTo(15_728_640L);
                });
    }

    @Test
    void maxTarballBytesAboveTheAgentExtractionCapStopsTheContext() {
        runner.withPropertyValues("app.github.max-tarball-bytes=52428801")
                .run(ctx -> assertThat(ctx).getFailure().hasStackTraceContaining("app.github.max-tarball-bytes"));
        runner.withPropertyValues("app.github.max-tarball-bytes=52428800")
                .run(ctx -> assertThat(ctx).hasNotFailed());
    }

    @Test
    void nonPositiveMaxTarballBytesStopsTheContext() {
        runner.withPropertyValues("app.github.max-tarball-bytes=0")
                .run(ctx -> assertThat(ctx).getFailure().hasStackTraceContaining("app.github.max-tarball-bytes"));
        runner.withPropertyValues("app.github.max-tarball-bytes=-1")
                .run(ctx -> assertThat(ctx).getFailure().hasStackTraceContaining("app.github.max-tarball-bytes"));
    }
}
