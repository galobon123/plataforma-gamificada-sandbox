package ar.edu.utn.frc.tup.p4.grading.domain.manifest;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import ar.edu.utn.frc.tup.p4.grading.adapter.controller.GradingManifestResponse;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * In-depth domain invariant and protocol-B serialization tests for {@link GradingManifest}.
 * Guarantees runner contracts, resource boundary checks, and JSON wire safety.
 */
class GradingManifestInvariantsTest {

    private static final String VALID_DIGEST_IMAGE =
            "ghcr.io/utn-tup-p4/runners/java21-runner@sha256:" + "f".repeat(64);

    /** Unconfigured mapper: snake_case must come from the response's own {@code @JsonProperty}. */
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    @DisplayName("ManifestLimit preserves boundary values for runner sandbox cgroups")
    void manifestLimitsPreservesBoundaryValues() {
        ManifestLimits limits = new ManifestLimits(
                new BigDecimal("0.50"),
                512,
                256,
                60,
                524_288,
                5_242_880L
        );

        assertThat(limits.cpus()).isEqualByComparingTo(new BigDecimal("0.50"));
        assertThat(limits.memoryMb()).isEqualTo(512);
        assertThat(limits.pids()).isEqualTo(256);
        assertThat(limits.timeoutSec()).isEqualTo(60);
        assertThat(limits.maxResultBytes()).isEqualTo(524_288);
        assertThat(limits.maxTarballBytes()).isEqualTo(5_242_880L);
    }

    @Test
    @DisplayName("ManifestSuite allows method level granularity and handles optional methods")
    void manifestSuiteHandlesMethodTargeting() {
        ManifestSuite suiteWithMethods = new ManifestSuite(
                "unit-tests",
                List.of("ar.edu.utn.CalculatorTest"),
                List.of("testAddition", "testDivision"),
                90
        );

        assertThat(suiteWithMethods.id()).isEqualTo("unit-tests");
        assertThat(suiteWithMethods.classes()).containsExactly("ar.edu.utn.CalculatorTest");
        assertThat(suiteWithMethods.methods()).containsExactly("testAddition", "testDivision");
        assertThat(suiteWithMethods.timeoutSeconds()).isEqualTo(90);

        ManifestSuite suiteWithoutMethods = new ManifestSuite(
                "all-tests",
                List.of("ar.edu.utn.IntegrationTest"),
                null,
                180
        );
        assertThat(suiteWithoutMethods.methods()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "ghcr.io/utn/runner:latest",
            "docker.io/library/runner:v1.2",
            "registry.internal.net/runner@sha256:12345",
            "runner-without-tag-or-digest"
    })
    @DisplayName("RunnerSpec rejects images without pinned 64-char sha256 digest")
    void runnerSpecRejectsNonDigestImages(String invalidImage) {
        ManifestLimits limits = new ManifestLimits(new BigDecimal("1"), 512, 128, 60, 65_536, 1_048_576L);
        assertThatThrownBy(() -> new RunnerSpec(invalidImage, limits))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("GradingManifest enforces strict job prefix on material source and result routes")
    void gradingManifestEnforcesJobPrefixOnRoutes() {
        String jobId = "12345";
        RunnerSpec runner = new RunnerSpec(VALID_DIGEST_IMAGE,
                new ManifestLimits(new BigDecimal("1"), 512, 128, 60, 65_536, 1_048_576L));
        ManifestMaterial validMaterial = new ManifestMaterial(
                "/grading-jobs/12345/source.tar",
                "/grading-jobs/12345/tests.tar",
                "template/tests"
        );
        List<ManifestSuite> suites = List.of(new ManifestSuite("suite1", List.of("Test1"), null, 60));

        GradingManifest manifest = new GradingManifest(
                jobId,
                runner,
                validMaterial,
                suites,
                "/grading-jobs/12345/result"
        );

        assertThat(manifest.jobId()).isEqualTo(jobId);
        assertThat(manifest.material().source()).isEqualTo("/grading-jobs/12345/source.tar");
        assertThat(manifest.material().tests()).isEqualTo("/grading-jobs/12345/tests.tar");
        assertThat(manifest.result()).isEqualTo("/grading-jobs/12345/result");

        assertThatThrownBy(() -> new GradingManifest(
                jobId,
                runner,
                new ManifestMaterial("/grading-jobs/99999/source.tar", "/grading-jobs/12345/tests.tar", "dir"),
                suites,
                "/grading-jobs/12345/result"
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("material.source");

        assertThatThrownBy(() -> new GradingManifest(
                jobId,
                runner,
                new ManifestMaterial("/grading-jobs/12345/source.tar", "/grading-jobs/99999/tests.tar", "dir"),
                suites,
                "/grading-jobs/12345/result"
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("material.tests");

        assertThatThrownBy(() -> new GradingManifest(
                jobId,
                runner,
                validMaterial,
                suites,
                "/grading-jobs/99999/result"
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("result must start with");
    }

    @Test
    @DisplayName("Manifest serializes to and deserializes from protocol-B snake_case JSON")
    void manifestJsonSerializationRoundTrip() throws Exception {
        String jobId = "8888";
        RunnerSpec runner = new RunnerSpec(VALID_DIGEST_IMAGE,
                new ManifestLimits(new BigDecimal("2.0"), 1024, 256, 120, 1_048_576, 10_485_760L));
        ManifestMaterial material = new ManifestMaterial(
                "/grading-jobs/8888/source.tar",
                "/grading-jobs/8888/tests.tar",
                "src/test/java"
        );
        ManifestSuite suite = new ManifestSuite("core", List.of("org.example.AppTest"), List.of("testApp"), 60);

        GradingManifest manifest = new GradingManifest(
                jobId,
                runner,
                material,
                List.of(suite),
                "/grading-jobs/8888/result"
        );

        GradingManifestResponse response = GradingManifestResponse.from(manifest);
        String json = objectMapper.writeValueAsString(response);

        assertThat(json).contains("\"job_id\":\"8888\"");
        assertThat(json).contains("\"schema_version\":1");
        assertThat(json).contains("\"overlay\":\"TESTS_OVERRIDE_SOURCE\"");
        assertThat(json).contains("\"max_tarball_bytes\":10485760");

        GradingManifestResponse deserialized = objectMapper.readValue(json, GradingManifestResponse.class);
        assertThat(deserialized.jobId()).isEqualTo(manifest.jobId());
        assertThat(deserialized.schemaVersion()).isEqualTo(manifest.schemaVersion());
        assertThat(deserialized.overlay()).isEqualTo(manifest.overlay());
        assertThat(deserialized.result()).isEqualTo(manifest.result());
        assertThat(deserialized.material().source()).isEqualTo(manifest.material().source());
        assertThat(deserialized.runner().image()).isEqualTo(manifest.runner().image());
    }
}
