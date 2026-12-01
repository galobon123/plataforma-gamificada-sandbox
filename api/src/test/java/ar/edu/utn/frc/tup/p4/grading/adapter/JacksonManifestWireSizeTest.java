package ar.edu.utn.frc.tup.p4.grading.adapter;

import ar.edu.utn.frc.tup.p4.grading.domain.manifest.GradingManifest;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestLimits;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestMaterial;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestSuite;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.RunnerSpec;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The wire caps of a manifest, measured on its Jackson serialization. */
class JacksonManifestWireSizeTest {

    private static final String IMAGE = "ghcr.io/test/runner@sha256:" + "a".repeat(64);

    private final JacksonManifestWireSize wireSize = new JacksonManifestWireSize();

    private static GradingManifest manifest(final String jobId, final String source, final String result,
                                            final List<ManifestSuite> suites) {
        final ManifestLimits limits = new ManifestLimits(new BigDecimal("2"), 1024, 512, 120, 1_048_576, 10_485_760L);
        return new GradingManifest(jobId, new RunnerSpec(IMAGE, limits),
                new ManifestMaterial(source, "/grading-jobs/42/tests.tar", "template/tests"), suites, result);
    }

    @Test
    void rejectsManifestExceedingMaxBytes() {
        // 100 suites with long ids and long class names exceeding 320 KiB (if not checked earlier)
        // or a synthetic suite list that exceeds MAX_BYTES
        final List<String> classes = java.util.stream.IntStream.rangeClosed(1, 100)
                .mapToObj(i -> "com.example.verylongpackagename.module.submodule.service.TestClassWithSuperLongName" + i)
                .toList();
        final List<ManifestSuite> manySuites = java.util.stream.IntStream.rangeClosed(1, 60)
                .mapToObj(i -> new ManifestSuite("suite_with_very_long_identifier_padding_bytes_to_reach_limits_" + i, classes, null, 120))
                .toList();

        assertThatThrownBy(() -> wireSize.verify(manifest("42", "/grading-jobs/42/source.tar",
                "/grading-jobs/42/result", manySuites)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("320 KiB");
    }

    private static List<ManifestSuite> suitesOfWireSize(final int count) {
        final String cls = "c".repeat(80);
        final List<String> classes = java.util.stream.IntStream.rangeClosed(1, 100)
                .mapToObj(i -> cls.substring(0, 76) + String.format("%04d", i)).toList();
        return java.util.stream.IntStream.rangeClosed(1, count)
                .mapToObj(i -> new ManifestSuite("s" + i, classes, null, 120)).toList();
    }

    @Test
    void acceptsAManifestWhoseWireSizeIsUnderBothCaps() {
        final GradingManifest m = manifest("42", "/grading-jobs/42/source.tar", "/grading-jobs/42/result",
                suitesOfWireSize(30));

        assertThatCode(() -> wireSize.verify(m)).doesNotThrowAnyException();
    }

    @Test
    void rejectsSuitesWhoseWireSizeExceedsTheRunnerSuitesCap() {
        final GradingManifest m = manifest("42", "/grading-jobs/42/source.tar", "/grading-jobs/42/result",
                suitesOfWireSize(32));

        assertThatThrownBy(() -> wireSize.verify(m))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("suites.json exceeds 262144 bytes (256 KiB)");
    }
}
