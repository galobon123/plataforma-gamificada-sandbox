package ar.edu.utn.frc.tup.p4.testbuilder;

import ar.edu.utn.frc.tup.p4.grading.domain.manifest.GradingManifest;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestSuite;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class GradingManifestTestBuilderTest {

    @Test
    @DisplayName("aGradingManifest builds a compliant protocol-B manifest")
    void buildsValidManifest() {
        final GradingManifest manifest = GradingManifestTestBuilder.aGradingManifest()
                .withJobId("84")
                .build();

        assertThat(manifest.jobId()).isEqualTo("84");
        assertThat(manifest.runner().limits().cpus()).isEqualTo(new BigDecimal("2.0"));
        assertThat(manifest.runner().limits().memoryMb()).isEqualTo(1024);
        assertThat(manifest.material().source()).isEqualTo("/grading-jobs/84/source.tar");
        assertThat(manifest.material().tests()).isEqualTo("/grading-jobs/84/tests.tar");
        assertThat(manifest.result()).isEqualTo("/grading-jobs/84/result");
        assertThat(manifest.suites()).hasSize(1);
    }

    @Test
    @DisplayName("withSuites replaces suites list and validates contract")
    void buildsManifestWithCustomSuites() {
        final ManifestSuite suite1 = new ManifestSuite("suite-alpha", List.of("pkg.AlphaTest"), null, 120);
        final ManifestSuite suite2 = new ManifestSuite("suite-beta", List.of("pkg.BetaTest"), List.of("testMethod"), 60);

        final GradingManifest manifest = GradingManifestTestBuilder.aGradingManifest()
                .withSuites(List.of(suite1, suite2))
                .build();

        assertThat(manifest.suites()).containsExactly(suite1, suite2);
    }
}
