package ar.edu.utn.frc.tup.p4.testbuilder;

import ar.edu.utn.frc.tup.p4.grading.domain.manifest.GradingManifest;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestLimits;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestMaterial;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestSuite;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.RunnerSpec;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ManifestComponentsTestBuilderTest {

    @Test
    @DisplayName("ManifestLimitsTestBuilder builds limits instance with customizable values")
    void buildsManifestLimits() {
        final ManifestLimits limits = ManifestLimitsTestBuilder.aManifestLimits()
                .withCpus(new BigDecimal("4.0"))
                .withMemoryMb(2048)
                .withPids(512)
                .withTimeoutSec(300)
                .withMaxResultBytes(524_288)
                .withMaxTarballBytes(20_971_520L)
                .build();

        assertThat(limits.cpus()).isEqualTo(new BigDecimal("4.0"));
        assertThat(limits.memoryMb()).isEqualTo(2048);
        assertThat(limits.pids()).isEqualTo(512);
        assertThat(limits.timeoutSec()).isEqualTo(300);
        assertThat(limits.maxResultBytes()).isEqualTo(524_288);
        assertThat(limits.maxTarballBytes()).isEqualTo(20_971_520L);
    }

    @Test
    @DisplayName("ManifestSuiteTestBuilder builds runner suite with methods")
    void buildsManifestSuite() {
        final ManifestSuite suite = ManifestSuiteTestBuilder.aManifestSuite()
                .withId("custom-suite")
                .withClasses(List.of("my.pkg.CustomTest"))
                .withMethods(List.of("testOne", "testTwo"))
                .withTimeoutSeconds(120)
                .build();

        assertThat(suite.id()).isEqualTo("custom-suite");
        assertThat(suite.classes()).containsExactly("my.pkg.CustomTest");
        assertThat(suite.methods()).containsExactly("testOne", "testTwo");
        assertThat(suite.timeoutSeconds()).isEqualTo(120);
    }

    @Test
    @DisplayName("ManifestMaterialTestBuilder builds material paths")
    void buildsManifestMaterial() {
        final ManifestMaterial material = ManifestMaterialTestBuilder.aManifestMaterial()
                .withSource("/grading-jobs/10/source.tar")
                .withTests("/grading-jobs/10/tests.tar")
                .withTestsPath("assignments/tp2")
                .build();

        assertThat(material.source()).isEqualTo("/grading-jobs/10/source.tar");
        assertThat(material.tests()).isEqualTo("/grading-jobs/10/tests.tar");
        assertThat(material.testsPath()).isEqualTo("assignments/tp2");
    }

    @Test
    @DisplayName("ManifestMaterialTestBuilder.forJob builds routes a GradingManifest of that job accepts")
    void forJobBuildsRoutesAcceptedByManifest() {
        final ManifestMaterial material = ManifestMaterialTestBuilder.aManifestMaterial().forJob("7").build();

        final GradingManifest manifest = new GradingManifest("7", RunnerSpecTestBuilder.aRunnerSpec().build(),
                material, List.of(ManifestSuiteTestBuilder.aManifestSuite().build()), "/grading-jobs/7/result");

        assertThat(manifest.material().source()).isEqualTo("/grading-jobs/7/source.tar");
        assertThat(manifest.material().tests()).isEqualTo("/grading-jobs/7/tests.tar");
    }

    @Test
    @DisplayName("GradingManifest rejects default material routes that belong to another job")
    void manifestRejectsMaterialOfAnotherJob() {
        final ManifestMaterial material = ManifestMaterialTestBuilder.aManifestMaterial().build();
        final RunnerSpec runner = RunnerSpecTestBuilder.aRunnerSpec().build();
        final List<ManifestSuite> suites = List.of(ManifestSuiteTestBuilder.aManifestSuite().build());

        assertThatThrownBy(() -> new GradingManifest("7", runner, material, suites, "/grading-jobs/7/result"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("/grading-jobs/7/");
    }

    @Test
    @DisplayName("RunnerSpecTestBuilder builds runner spec with pinned image")
    void buildsRunnerSpec() {
        final String image = "my-registry/runner@sha256:0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
        final RunnerSpec spec = RunnerSpecTestBuilder.aRunnerSpec()
                .withImage(image)
                .build();

        assertThat(spec.image()).isEqualTo(image);
        assertThat(spec.limits()).isNotNull();
    }
}
