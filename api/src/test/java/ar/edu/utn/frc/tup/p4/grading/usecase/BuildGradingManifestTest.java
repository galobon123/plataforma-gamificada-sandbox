package ar.edu.utn.frc.tup.p4.grading.usecase;

import ar.edu.utn.frc.tup.p4.grading.domain.manifest.RunnerKind;

import ar.edu.utn.frc.tup.p4.grading.GradingProfileFixtures;
import ar.edu.utn.frc.tup.p4.grading.adapter.JacksonManifestWireSize;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingConfigParser;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.GradingJobNotFoundException;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.GradingManifest;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestInputs;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestSuite;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestUnavailableException;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingProfileCatalog;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.GradingProfile;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.GradingProfileTestFixtures;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.ToolSnapshot;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.ToolSnapshotUnreadableException;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BuildGradingManifestTest {

    private static final String IMAGE = "ghcr.io/test/runner@sha256:" + "a".repeat(64);
    private static final String YML_IMAGE = "ghcr.io/teacher/other@sha256:" + "b".repeat(64);
    private static final GradingProfile PROFILE = GradingProfileFixtures.withoutMinimums(
            "java21-junit",
            "Java 21 + JUnit 5",
            true,
            IMAGE,
            null,
            null,
            new BigDecimal("2"),
            512,
            90,
            768,
            120,
            1024,
            List.of(10, 20, 30, 60, 90, 120),
            List.of(256, 512, 768, 1024),
            GradingProfileTestFixtures.SEED.cardTypes(), null
    );
    private static final int MAX_RESULT_BYTES = 1_048_576;

    private static final String BASE_YML = """
            schemaVersion: 1
            profile: java21-junit
            image: %s
            %s
            suites:
              - id: basicos
                name: Básicos
                points: 60
                select:
                  classes: [ej4.BasicTest]
                scoring: proportional
              - id: bordes
                name: Bordes
                points: 40
                select:
                  classes: [ej4.EdgeTest]
                  methods: [vacio, negativo]
                scoring: all_or_nothing
            """;

    private static final String YML_WITHOUT_IMAGE = """
            schemaVersion: 1
            profile: java21-junit
            suites:
              - id: basicos
                name: Básicos
                points: 100
                select:
                  classes: [ej4.BasicTest]
                scoring: proportional
            """;

    /** Same YAML → JSON conversion PendingJobStep stores in grading_config. */
    private static String configJson(final String yaml) throws Exception {
        return new ObjectMapper().writeValueAsString(new Yaml(new SafeConstructor(new LoaderOptions())).load(yaml));
    }

    private static String yml(final String image, final String limitsBlock) {
        return BASE_YML.formatted(image, limitsBlock);
    }

    private static final long DEFAULT_MAX_TARBALL_BYTES = 10_485_760L;

    private static BuildGradingManifest useCase(final ManifestInputs inputs) {
        return useCase(inputs, PROFILE);
    }

    private static BuildGradingManifest useCase(final ManifestInputs inputs, final GradingProfile profile) {
        return useCase(inputs, profile, DEFAULT_MAX_TARBALL_BYTES);
    }

    private static BuildGradingManifest useCase(final ManifestInputs inputs, final GradingProfile profile,
                                                final long maxTarballBytes) {
        final GradingProfileCatalog catalog = GradingProfileFixtures.catalog(profile);
        return new BuildGradingManifest(id -> id == inputs.jobId() ? Optional.of(inputs) : Optional.empty(),
                GradingProfileFixtures.parser(catalog), catalog, new JacksonManifestWireSize(), MAX_RESULT_BYTES,
                maxTarballBytes);
    }

    private static ManifestInputs job(final String configJson) {
        return new ManifestInputs(42L, "java21-junit", "template/tests/generated", configJson);
    }

    @Test
    void usesProfileDefaultsWhenTheYmlHasNoLimits() throws Exception {
        final GradingManifest m = useCase(job(configJson(yml(IMAGE, "")))).build(42L);

        assertThat(m.jobId()).isEqualTo("42");
        assertThat(m.runner().image()).isEqualTo(IMAGE);
        assertThat(m.runner().limits().cpus()).isEqualByComparingTo("2");
        assertThat(m.runner().limits().pids()).isEqualTo(512);
        assertThat(m.runner().limits().timeoutSec()).isEqualTo(90);
        assertThat(m.runner().limits().memoryMb()).isEqualTo(768);
        assertThat(m.runner().limits().maxResultBytes()).isEqualTo(MAX_RESULT_BYTES);
        assertThat(m.runner().limits().maxTarballBytes()).isEqualTo(DEFAULT_MAX_TARBALL_BYTES);
    }

    @Test
    void imageCpusAndPidsComeFromTheCatalogProfile() throws Exception {
        final String customImage = "ghcr.io/custom/runner@sha256:" + "c".repeat(64);
        final GradingProfile customProfile = GradingProfileFixtures.withoutMinimums(
                "java21-junit", "Custom Java 21", true, customImage, null, null,
                new BigDecimal("3.50"), 256, 45, 384, 120, 1024,
                List.of(15, 30, 45, 60, 120), List.of(256, 384, 512, 1024),
                GradingProfileTestFixtures.SEED.cardTypes(), null
        );

        final GradingManifest m = useCase(job(configJson(YML_WITHOUT_IMAGE)), customProfile).build(42L);

        assertThat(m.runner().image()).isEqualTo(customImage);
        assertThat(m.runner().limits().cpus()).isEqualByComparingTo("3.50");
        assertThat(m.runner().limits().pids()).isEqualTo(256);
        assertThat(m.runner().limits().timeoutSec()).isEqualTo(45);
        assertThat(m.runner().limits().memoryMb()).isEqualTo(384);
    }

    @Test
    void usesConfiguredMaxTarballBytesInManifest() throws Exception {
        final long customTarballBytes = 20_971_520L;
        final GradingManifest m = useCase(job(configJson(yml(IMAGE, ""))), PROFILE, customTarballBytes).build(42L);

        assertThat(m.runner().limits().maxTarballBytes()).isEqualTo(customTarballBytes);
    }

    @Test
    void rejectsNonPositiveMaxTarballBytes() {
        assertThatThrownBy(() -> new BuildGradingManifest(id -> Optional.empty(),
                GradingProfileFixtures.parser(), GradingProfileFixtures.catalog(PROFILE),
                new JacksonManifestWireSize(), MAX_RESULT_BYTES, 0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maxTarballBytes must be at least 1");

        assertThatThrownBy(() -> new BuildGradingManifest(id -> Optional.empty(),
                GradingProfileFixtures.parser(), GradingProfileFixtures.catalog(PROFILE),
                new JacksonManifestWireSize(), MAX_RESULT_BYTES, -1))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maxTarballBytes must be at least 1");
    }

    @Test
    void usesTheYmlLimitsWhenPresent() throws Exception {
        final GradingManifest m = useCase(job(configJson(yml(IMAGE,
                "limits: {timeoutSec: 60, memoryMb: 512}")))).build(42L);

        assertThat(m.runner().limits().timeoutSec()).isEqualTo(60);
        assertThat(m.runner().limits().memoryMb()).isEqualTo(512);
        assertThat(m.suites()).extracting(ManifestSuite::timeoutSeconds).containsOnly(60);
    }

    /**
     * Unreachable while the profile maximum is 120 s; pins {@code min(timeout_sec, 3600)} for the day it grows.
     */
    @Test
    void capsTheSuiteTimeoutAt3600SecondsButNotTheRunTimeout() throws Exception {
        final GradingManifest m = useCase(job(configJson(yml(IMAGE, "limits: {timeoutSec: 7200}")))).build(42L);

        assertThat(m.runner().limits().timeoutSec()).isEqualTo(7200);
        assertThat(m.suites()).extracting(ManifestSuite::timeoutSeconds).containsOnly(3600);
    }

    @Test
    void buildsPathsUnderTheJobPrefixAndCopiesTestsPath() throws Exception {
        final GradingManifest m = useCase(job(configJson(yml(IMAGE, "")))).build(42L);

        assertThat(m.material().source()).isEqualTo("/grading-jobs/42/source.tar");
        assertThat(m.material().tests()).isEqualTo("/grading-jobs/42/tests.tar");
        assertThat(m.material().testsPath()).isEqualTo("template/tests/generated");
        assertThat(m.result()).isEqualTo("/grading-jobs/42/result");
    }

    @Test
    void keepsSuiteOrderAndRunnerShape() throws Exception {
        final GradingManifest m = useCase(job(configJson(yml(IMAGE, "")))).build(42L);

        assertThat(m.suites()).containsExactly(
                new ManifestSuite("basicos", java.util.List.of("ej4.BasicTest"), null, 90),
                new ManifestSuite("bordes", java.util.List.of("ej4.EdgeTest"),
                        java.util.List.of("vacio", "negativo"), 90));
    }

    /** A dry-run stores its draft as grading_config at dispatch, so the manifest reads it like any job. */
    @Test
    void manifestOfADryRunJobComesFromTheStoredGradingConfig() throws Exception {
        final GradingManifest m = useCase(job(configJson(YML_WITHOUT_IMAGE))).build(42L);

        assertThat(m.runner().image()).isEqualTo(IMAGE);
        assertThat(m.suites()).containsExactly(
                new ManifestSuite("basicos", java.util.List.of("ej4.BasicTest"), null, 90));
    }

    @Test
    void methodsWithMoreThanOneClassMakeTheManifestUnavailable() throws Exception {
        final String yaml = """
                schemaVersion: 1
                profile: java21-junit
                image: %s
                suites:
                  - id: varias
                    name: Varias
                    points: 50
                    select:
                      classes: [ej4.ATest, ej4.BTest]
                      methods: [uno]
                    scoring: proportional
                """.formatted(IMAGE);

        assertThatThrownBy(() -> useCase(job(configJson(yaml))).build(42L))
                .isInstanceOf(ManifestUnavailableException.class)
                .hasMessageContaining("varias");
    }

    @Test
    void emptyMethodsLeaveTheKeyAbsent() throws Exception {
        final String yaml = """
                schemaVersion: 1
                profile: java21-junit
                image: %s
                suites:
                  - id: vacia
                    name: Vacia
                    points: 100
                    select:
                      classes: [ej4.CTest]
                      methods: []
                    scoring: proportional
                """.formatted(IMAGE);

        final GradingManifest m = useCase(job(configJson(yaml))).build(42L);

        assertThat(m.suites()).extracting(ManifestSuite::methods).containsExactly((java.util.List<String>) null);
    }

    @Test
    void suiteIdOutsideTheRunnerPatternIsUnavailableNamingIt() throws Exception {
        final String yaml = BASE_YML.formatted(IMAGE, "").replace("id: basicos", "id: suite 1");

        assertThatThrownBy(() -> useCase(job(configJson(yaml))).build(42L))
                .isInstanceOf(ManifestUnavailableException.class)
                .hasMessageContaining("suite 1");
    }

    @Test
    void yamlAmbiguousSuiteIdsComeBackAsTheSameStrings() throws Exception {
        final String yaml = """
                schemaVersion: 1
                profile: java21-junit
                image: %s
                suites:
                  - {id: "yes", name: A, points: 98, select: {classes: [yes.YesTest]}, scoring: proportional}
                  - {id: "null", name: B, points: 1, select: {classes: [p.NullTest]}, scoring: proportional}
                  - {id: "1.0", name: C, points: 1, select: {classes: [p.NumTest]}, scoring: proportional}
                """.formatted(IMAGE);

        final GradingManifest m = useCase(job(configJson(yaml))).build(42L);

        assertThat(m.suites()).extracting(ManifestSuite::id).containsExactly("yes", "null", "1.0");
        assertThat(m.suites()).extracting(ManifestSuite::classes)
                .containsExactly(java.util.List.of("yes.YesTest"), java.util.List.of("p.NullTest"),
                        java.util.List.of("p.NumTest"));
    }

    @Test
    void ignoresADifferentYmlImageAndLogsAWarn() throws Exception {
        final Logger logger = (Logger) LoggerFactory.getLogger(BuildGradingManifest.class);
        final ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        final GradingManifest m;
        try {
            m = useCase(job(configJson(yml(YML_IMAGE, "")))).build(42L);
        } finally {
            logger.detachAppender(appender);
        }

        assertThat(m.runner().image()).isEqualTo(IMAGE);
        assertThat(appender.list).anySatisfy(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.WARN);
            assertThat(event.getFormattedMessage()).contains("42", YML_IMAGE, IMAGE);
        });
    }

    @Test
    void warnsWheneverTheYmlDeclaresAnImage() throws Exception {
        final Logger logger = (Logger) LoggerFactory.getLogger(BuildGradingManifest.class);
        final ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            useCase(job(configJson(yml(IMAGE, "")))).build(42L);
        } finally {
            logger.detachAppender(appender);
        }

        assertThat(appender.list).anySatisfy(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.WARN);
            assertThat(event.getFormattedMessage())
                    .contains("grading.yml 'image' is deprecated and ignored")
                    .contains("job 42 declared '" + IMAGE + "'")
                    .contains("profile 'java21-junit' image '" + IMAGE + "' used");
        });
    }

    @Test
    void noWarnWithoutImage() throws Exception {
        final Logger logger = (Logger) LoggerFactory.getLogger(BuildGradingManifest.class);
        final ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        final GradingManifest m;
        try {
            m = useCase(job(configJson(YML_WITHOUT_IMAGE))).build(42L);
        } finally {
            logger.detachAppender(appender);
        }

        assertThat(m.runner().image()).isEqualTo(IMAGE);
        assertThat(appender.list).noneMatch(event -> event.getLevel() == Level.WARN);
    }

    @Test
    void controlCharactersOfTheYmlImageNeverReachTheLog() throws Exception {
        final Logger logger = (Logger) LoggerFactory.getLogger(BuildGradingManifest.class);
        final ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            // Control characters arrive through JSON escapes, as a teacher-authored value would.
            final String json = configJson(yml("IMGX", "")).replace("IMGX", "evil\\nFAKE LOG LINE\\r\\t");
            useCase(job(json)).build(42L);
        } finally {
            logger.detachAppender(appender);
        }

        assertThat(appender.list).anySatisfy(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.WARN);
            assertThat(event.getFormattedMessage()).contains("evil").doesNotContain("\n", "\r", "\t");
        });
    }

    @Test
    void unknownJobIsNotFound() {
        assertThatThrownBy(() -> useCase(job("{}")).build(7L))
                .isInstanceOf(GradingJobNotFoundException.class)
                .hasMessageContaining("7");
    }

    @Test
    void absentOrBlankConfigIsUnavailable() {
        assertThatThrownBy(() -> useCase(job(null)).build(42L))
                .isInstanceOf(ManifestUnavailableException.class).hasMessageContaining("grading_config");
        assertThatThrownBy(() -> useCase(job("  ")).build(42L))
                .isInstanceOf(ManifestUnavailableException.class).hasMessageContaining("grading_config");
    }

    @Test
    void unreadableConfigIsUnavailable() {
        assertThatThrownBy(() -> useCase(job("{not json")).build(42L))
                .isInstanceOf(ManifestUnavailableException.class).hasMessageContaining("42");
        assertThatThrownBy(() -> useCase(job("[]")).build(42L))
                .isInstanceOf(ManifestUnavailableException.class);
        assertThatThrownBy(() -> useCase(job("\"x\"")).build(42L))
                .isInstanceOf(ManifestUnavailableException.class);
    }

    @Test
    void profileWithoutConfigurationIsUnavailableNamingIt() throws Exception {
        final ManifestInputs other = new ManifestInputs(42L, "python3-pytest", "t", configJson(yml(IMAGE, "")));
        assertThatThrownBy(() -> useCase(other).build(42L))
                .isInstanceOf(ManifestUnavailableException.class).hasMessageContaining("python3-pytest");
    }

    @Test
    void storedYmlLimitsAboveCurrentProfileMaximumBuildsManifest() throws Exception {
        // Stored when the maximum was higher; building manifest uses stored limits without re-validating against today's policy.
        final GradingManifest m = useCase(job(configJson(yml(IMAGE, "limits: {timeoutSec: 999}")))).build(42L);
        assertThat(m.runner().limits().timeoutSec()).isEqualTo(999);
    }

    @Test
    void moreThanOneHundredSuitesIsUnavailable() throws Exception {
        final StringBuilder yaml = new StringBuilder("schemaVersion: 1\nprofile: java21-junit\nimage: ")
                .append(IMAGE).append("\nsuites:\n");
        for (int i = 0; i < 101; i++) {
            yaml.append("  - {id: s").append(i).append(", name: S").append(i)
                    .append(", points: 1, select: {classes: [p.T").append(i).append("]}, scoring: proportional}\n");
        }
        assertThatThrownBy(() -> useCase(job(configJson(yaml.toString()))).build(42L))
                .isInstanceOf(ManifestUnavailableException.class).hasMessageContaining("101");
    }

    @Test
    void storedTestsPathWithTrailingSlashIsUnavailable() throws Exception {
        final ManifestInputs legacy = new ManifestInputs(42L, "java21-junit", "template/tests/", configJson(yml(IMAGE, "")));
        assertThatThrownBy(() -> useCase(legacy).build(42L))
                .isInstanceOf(ManifestUnavailableException.class).hasMessageContaining("tests_path");
    }

    @Test
    void largestAllowedGradingConfigProducesManifestUnder320KiBAndSuitesUnder256KiB() throws Exception {
        // Largest allowed config: 100 suites, 500 total classes (5 per suite), each class name has 256 chars
        final StringBuilder yaml = new StringBuilder("schemaVersion: 1\nprofile: java21-junit\nimage: ")
                .append(IMAGE).append("\nsuites:\n");
        // Valid 256-character class name: package (20 chars) + class (236 chars)
        final String basePkg = "pkg.subpkg.testmodule.";
        final String longClassSuffix = "A".repeat(256 - basePkg.length() - 4); // leaving room for index digits

        for (int s = 0; s < 100; s++) {
            final String suiteId = "suite_" + "x".repeat(50) + "_" + s; // 59 chars <= 64
            yaml.append("  - id: ").append(suiteId).append("\n")
                    .append("    name: Suite ").append(s).append("\n")
                    .append("    points: 1\n")
                    .append("    scoring: proportional\n")
                    .append("    select:\n")
                    .append("      classes:\n");
            for (int c = 0; c < 5; c++) {
                final int globalIndex = s * 5 + c;
                final String className = basePkg + longClassSuffix + String.format("%03d", globalIndex);
                yaml.append("        - ").append(className).append("\n");
            }
        }

        final GradingManifest manifest = useCase(job(configJson(yaml.toString()))).build(42L);
        assertThat(manifest.suites()).hasSize(100);

        final String manifestJson = new ObjectMapper().writeValueAsString(
                ar.edu.utn.frc.tup.p4.grading.adapter.controller.GradingManifestResponse.from(manifest));
        final byte[] manifestBytes = manifestJson.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(manifestBytes.length).isLessThanOrEqualTo(320 * 1024);

        final Map<String, Object> suitesEnvelope = Map.of(
                "schema", "sandbox.runner.suites/v1",
                "suites", manifest.suites().stream().map(st -> {
                    final Map<String, Object> map = new java.util.LinkedHashMap<>();
                    map.put("id", st.id());
                    map.put("classes", st.classes());
                    if (st.methods() != null) {
                        map.put("methods", st.methods());
                    }
                    map.put("timeout_seconds", st.timeoutSeconds());
                    return map;
                }).toList());
        final byte[] suitesJsonBytes = new ObjectMapper().writeValueAsBytes(suitesEnvelope);
        assertThat(suitesJsonBytes.length).isLessThanOrEqualTo(256 * 1024);
    }

    @Test
    void largestAllowedMethodsConfigProducesManifestUnder320KiBAndSuitesUnder256KiB() throws Exception {
        // Largest allowed methods config: 100 suites, 1 class each, 500 total methods (5 per suite)
        final StringBuilder yaml = new StringBuilder("schemaVersion: 1\nprofile: java21-junit\nimage: ")
                .append(IMAGE).append("\nsuites:\n");

        for (int s = 0; s < 100; s++) {
            final String suiteId = "suite_" + "x".repeat(50) + "_" + s; // 59 chars <= 64
            yaml.append("  - id: ").append(suiteId).append("\n")
                    .append("    name: Suite ").append(s).append("\n")
                    .append("    points: 1\n")
                    .append("    scoring: proportional\n")
                    .append("    select:\n")
                    .append("      classes: [\"pkg.TestClass").append(s).append("\"]\n")
                    .append("      methods:\n");
            for (int m = 0; m < 5; m++) {
                final String methodName = "testMethod_" + "m".repeat(35) + "_" + m;
                yaml.append("        - ").append(methodName).append("\n");
            }
        }

        final GradingManifest manifest = useCase(job(configJson(yaml.toString()))).build(42L);
        assertThat(manifest.suites()).hasSize(100);

        final String manifestJson = new ObjectMapper().writeValueAsString(
                ar.edu.utn.frc.tup.p4.grading.adapter.controller.GradingManifestResponse.from(manifest));
        final byte[] manifestBytes = manifestJson.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(manifestBytes.length).isLessThanOrEqualTo(320 * 1024);

        final Map<String, Object> suitesEnvelope = Map.of(
                "schema", "sandbox.runner.suites/v1",
                "suites", manifest.suites().stream().map(st -> {
                    final Map<String, Object> map = new java.util.LinkedHashMap<>();
                    map.put("id", st.id());
                    map.put("classes", st.classes());
                    if (st.methods() != null) {
                        map.put("methods", st.methods());
                    }
                    map.put("timeout_seconds", st.timeoutSeconds());
                    return map;
                }).toList());
        final byte[] suitesJsonBytes = new ObjectMapper().writeValueAsBytes(suitesEnvelope);
        assertThat(suitesJsonBytes.length).isLessThanOrEqualTo(256 * 1024);
    }

    @Test
    void storedJobWithLimitsAboveLoweredCatalogMaxBuildsManifest() throws Exception {
        final GradingProfileFixtures.InMemoryGradingProfileCatalog catalog = GradingProfileFixtures.catalog(
                GradingProfileFixtures.withoutMinimums(
                        "java21-junit", "Java 21 + JUnit 5", true, IMAGE, null, null,
                        new BigDecimal("2"), 512, 60, 512, 60, 512,
                        List.of(10, 20, 60), List.of(256, 512),
                        GradingProfileTestFixtures.SEED.cardTypes(), null
                )
        );
        final GradingConfigParser customParser = GradingProfileFixtures.parser(catalog);
        final ManifestInputs inputs = job(configJson(yml(IMAGE, "limits: {timeoutSec: 100, memoryMb: 768}")));
        final BuildGradingManifest manifestUseCase = new BuildGradingManifest(
                id -> Optional.of(inputs), customParser, catalog,
                new JacksonManifestWireSize(), MAX_RESULT_BYTES, DEFAULT_MAX_TARBALL_BYTES);

        final GradingManifest manifest = manifestUseCase.build(42L);

        assertThat(manifest.runner().image()).isEqualTo(IMAGE);
        assertThat(manifest.runner().limits().timeoutSec()).isEqualTo(100);
        assertThat(manifest.runner().limits().memoryMb()).isEqualTo(768);
    }

    @Test
    void storedJobWithDeactivatedCatalogProfileBuildsManifest() throws Exception {
        final GradingProfileFixtures.InMemoryGradingProfileCatalog catalog = GradingProfileFixtures.catalog(
                GradingProfileFixtures.withoutMinimums(
                        "java21-junit", "Java 21 + JUnit 5", false, IMAGE, null, null,
                        new BigDecimal("2"), 512, 120, 1024, 120, 1024,
                        List.of(10, 20, 30, 60, 120), List.of(256, 512, 1024),
                        GradingProfileTestFixtures.SEED.cardTypes(), null
                )
        );
        final GradingConfigParser customParser = GradingProfileFixtures.parser(catalog);
        final ManifestInputs inputs = job(configJson(yml(IMAGE, "")));
        final BuildGradingManifest manifestUseCase = new BuildGradingManifest(
                id -> Optional.of(inputs), customParser, catalog,
                new JacksonManifestWireSize(), MAX_RESULT_BYTES, DEFAULT_MAX_TARBALL_BYTES);

        final GradingManifest manifest = manifestUseCase.build(42L);

        assertThat(manifest.jobId()).isEqualTo("42");
        assertThat(manifest.runner().image()).isEqualTo(IMAGE);
        assertThat(manifest.runner().limits().cpus()).isEqualByComparingTo("2");
        assertThat(manifest.runner().limits().pids()).isEqualTo(512);
    }

    @Test
    void storedJobWithPointsNotSummingTo100BuildsManifest() throws Exception {
        final String yml = """
                schemaVersion: 1
                profile: java21-junit
                image: %s
                suites:
                  - id: basicos
                    name: Básicos
                    points: 40
                    select:
                      classes: [ej4.BasicTest]
                    scoring: proportional
                """.formatted(IMAGE);
        final GradingManifest manifest = useCase(job(configJson(yml))).build(42L);

        assertThat(manifest.jobId()).isEqualTo("42");
        assertThat(manifest.suites()).hasSize(1);
        assertThat(manifest.suites().get(0).id()).isEqualTo("basicos");
    }

    @Test
    void acceptsAStoredConfigWithVisibility() throws Exception {
        final String yml = """
                schemaVersion: 1
                profile: java21-junit
                image: %s
                suites:
                  - id: basicos
                    name: Básicos
                    points: 100
                    select:
                      classes: [ej4.BasicTest]
                    scoring: proportional
                    visibility: score
                """.formatted(IMAGE);
        final GradingManifest m = useCase(job(configJson(yml))).build(42L);
        assertThat(m.jobId()).isEqualTo("42");
        assertThat(m.suites()).hasSize(1);
        assertThat(m.suites().get(0).id()).isEqualTo("basicos");
    }

    @Test
    void preservesExistingRunnerImageFromInputsEvenIfProfileCatalogChanged() throws Exception {
        final String historicalImage = "ghcr.io/historical/runner@sha256:" + "9".repeat(64);
        final ManifestInputs inputs = new ManifestInputs(
                42L, "java21-junit", "template/tests/generated", configJson(yml(IMAGE, "")), historicalImage);

        final java.util.concurrent.atomic.AtomicBoolean storeCalled = new java.util.concurrent.atomic.AtomicBoolean(false);
        final ar.edu.utn.frc.tup.p4.grading.domain.port.GradingManifestSource source =
                new ar.edu.utn.frc.tup.p4.grading.domain.port.GradingManifestSource() {
                    @Override
                    public Optional<ManifestInputs> find(final long jobId) {
                        return Optional.of(inputs);
                    }

                    @Override
                    public boolean freezeLegacyTool(final long jobId, final ToolSnapshot snapshot) {
                        storeCalled.set(true);
                        return true;
                    }
                };

        final GradingProfileCatalog catalog = GradingProfileFixtures.catalog(PROFILE);
        final BuildGradingManifest uc = new BuildGradingManifest(
                source, GradingProfileFixtures.parser(catalog), catalog, new JacksonManifestWireSize(), MAX_RESULT_BYTES,
                DEFAULT_MAX_TARBALL_BYTES);

        final GradingManifest manifest = uc.build(42L);

        assertThat(manifest.runner().image()).isEqualTo(historicalImage);
        assertThat(storeCalled).isFalse();
    }

    @Test
    void resolvesAndFreezesTheWholeSnapshotWhenInputsHasNullRunnerImage() throws Exception {
        final ManifestInputs inputs = new ManifestInputs(
                42L, "java21-junit", "template/tests/generated", configJson(yml(IMAGE, "")), null);

        final java.util.concurrent.atomic.AtomicReference<ToolSnapshot> frozen =
                new java.util.concurrent.atomic.AtomicReference<>();
        final ar.edu.utn.frc.tup.p4.grading.domain.port.GradingManifestSource source =
                new ar.edu.utn.frc.tup.p4.grading.domain.port.GradingManifestSource() {
                    @Override
                    public Optional<ManifestInputs> find(final long jobId) {
                        return Optional.of(inputs);
                    }

                    @Override
                    public boolean freezeLegacyTool(final long jobId, final ToolSnapshot snapshot) {
                        frozen.set(snapshot);
                        return true;
                    }
                };

        final GradingProfileCatalog catalog = GradingProfileFixtures.catalog(PROFILE);
        final BuildGradingManifest uc = new BuildGradingManifest(
                source, GradingProfileFixtures.parser(catalog), catalog, new JacksonManifestWireSize(), MAX_RESULT_BYTES,
                DEFAULT_MAX_TARBALL_BYTES);

        final GradingManifest manifest = uc.build(42L);

        assertThat(manifest.runner().image()).isEqualTo(PROFILE.image());
        assertThat(frozen.get()).isEqualTo(ToolSnapshot.of(PROFILE));
        assertThat(manifest.runner().limits().cpus()).isEqualByComparingTo(PROFILE.cpus());
        assertThat(manifest.runner().limits().pids()).isEqualTo(PROFILE.pids());
    }

    @Test
    void aLostFreezeRaceBuildsFromWhatTheWinnerFroze() throws Exception {
        final ManifestInputs legacy = new ManifestInputs(
                42L, "java21-junit", "template/tests/generated", configJson(yml(IMAGE, "")), null);
        final java.util.concurrent.atomic.AtomicBoolean lost = new java.util.concurrent.atomic.AtomicBoolean(false);
        final ar.edu.utn.frc.tup.p4.grading.domain.port.GradingManifestSource source =
                new ar.edu.utn.frc.tup.p4.grading.domain.port.GradingManifestSource() {
                    @Override
                    public Optional<ManifestInputs> find(final long jobId) {
                        return Optional.of(lost.get() ? snapshotted(legacy.gradingConfigJson()) : legacy);
                    }

                    @Override
                    public boolean freezeLegacyTool(final long jobId, final ToolSnapshot snapshot) {
                        lost.set(true);
                        return false;
                    }
                };
        final GradingProfileCatalog catalog = GradingProfileFixtures.catalog(PROFILE);
        final BuildGradingManifest uc = new BuildGradingManifest(
                source, GradingProfileFixtures.parser(catalog), catalog, new JacksonManifestWireSize(), MAX_RESULT_BYTES,
                DEFAULT_MAX_TARBALL_BYTES);

        final GradingManifest manifest = uc.build(42L);

        assertThat(manifest.runner().image()).isEqualTo(SNAP_IMAGE);
        assertThat(manifest.runner().limits().pids()).isEqualTo(SNAPSHOT.pids());
    }

    @Test
    void manifestOverTheWireCapIsUnavailableWithTheCapMessage() throws Exception {
        final GradingProfileCatalog catalog = GradingProfileFixtures.catalog(PROFILE);
        final ManifestInputs inputs = job(configJson(BASE_YML.formatted(IMAGE, "")));
        final BuildGradingManifest build = new BuildGradingManifest(id -> Optional.of(inputs),
                GradingProfileFixtures.parser(catalog), catalog,
                manifest -> {
                    throw new IllegalArgumentException("manifest exceeds 327680 bytes (320 KiB), got 400000");
                },
                MAX_RESULT_BYTES, DEFAULT_MAX_TARBALL_BYTES);

        assertThatThrownBy(() -> build.build(42L))
                .isInstanceOf(ManifestUnavailableException.class)
                .hasMessageContaining("320 KiB");
    }

    private static final String SNAP_IMAGE = "ghcr.io/frozen/runner@sha256:" + "f".repeat(64);
    private static final ToolSnapshot SNAPSHOT =
            new ToolSnapshot(SNAP_IMAGE, "1.2.2", new BigDecimal("1.25"), 64, 33, 300, 90, 600);

    private static ManifestInputs snapshotted(final String configJson) {
        return new ManifestInputs(42L, "java21-junit", "template/tests/generated", configJson, SNAP_IMAGE, SNAPSHOT);
    }

    /** Catalog and storage that fail the test when a snapshotted job touches them. */
    private static BuildGradingManifest useCaseThatForbidsTheCatalog(final ManifestInputs inputs) {
        final GradingProfileCatalog forbidden = new GradingProfileCatalog() {
            @Override
            public Optional<GradingProfile> find(final String id) {
                throw new AssertionError("the live catalog must not be read for a snapshotted job");
            }

            @Override
            public List<GradingProfile> findAll() {
                throw new AssertionError("the live catalog must not be read for a snapshotted job");
            }

            @Override
            public List<GradingProfile> findActive() {
                throw new AssertionError("the live catalog must not be read for a snapshotted job");
            }
        };
        return new BuildGradingManifest(new ar.edu.utn.frc.tup.p4.grading.domain.port.GradingManifestSource() {
            @Override
            public Optional<ManifestInputs> find(final long jobId) {
                return Optional.of(inputs);
            }

            @Override
            public boolean freezeLegacyTool(final long jobId, final ToolSnapshot snapshot) {
                throw new AssertionError("a snapshotted job never freezes a legacy snapshot");
            }
        }, GradingProfileFixtures.parser(GradingProfileFixtures.catalog(PROFILE)), forbidden,
                new JacksonManifestWireSize(), MAX_RESULT_BYTES, DEFAULT_MAX_TARBALL_BYTES);
    }

    @Test
    void aSnapshottedJobTakesImageAndLimitsFromTheSnapshotWithoutTheCatalog() throws Exception {
        final GradingManifest m = useCaseThatForbidsTheCatalog(snapshotted(configJson(YML_WITHOUT_IMAGE))).build(42L);

        assertThat(m.runner().image()).isEqualTo(SNAP_IMAGE);
        assertThat(m.runner().limits().cpus()).isEqualByComparingTo("1.25");
        assertThat(m.runner().limits().pids()).isEqualTo(64);
        assertThat(m.runner().limits().timeoutSec()).isEqualTo(33);
        assertThat(m.runner().limits().memoryMb()).isEqualTo(300);
    }

    @Test
    void aDotnetSnapshotKeepsItsRunnerKindWithoutTheLiveCatalog() throws Exception {
        ToolSnapshot dotnet = new ToolSnapshot(SNAP_IMAGE, "10.0.401", new BigDecimal("1.00"),
                128, 30, 512, 60, 1024, "DOTNET");
        ManifestInputs inputs = new ManifestInputs(42L, "dotnet10-mstest", "tests",
                configJson(YML_WITHOUT_IMAGE.replace("java21-junit", "dotnet10-mstest")), SNAP_IMAGE, dotnet);
        assertThat(useCaseThatForbidsTheCatalog(inputs).build(42L).runner().kind())
                .isEqualTo(RunnerKind.DOTNET);
    }

    @Test
    void anUnreadableSnapshotIsAJobThatCannotBeGraded() {
        final GradingProfileCatalog catalog = GradingProfileFixtures.catalog(PROFILE);
        final BuildGradingManifest build = new BuildGradingManifest(id -> {
            throw new ToolSnapshotUnreadableException("grading_job.tool_snapshot is unreadable: pids");
        }, GradingProfileFixtures.parser(catalog), catalog, new JacksonManifestWireSize(), MAX_RESULT_BYTES,
                DEFAULT_MAX_TARBALL_BYTES);

        assertThatThrownBy(() -> build.build(42L))
                .isInstanceOf(ManifestUnavailableException.class)
                .hasMessageContaining("42")
                .hasMessageContaining("tool_snapshot is unreadable");
    }

    @Test
    void theYmlLimitsStillOverrideTheSnapshotDefaults() throws Exception {
        final GradingManifest m = useCaseThatForbidsTheCatalog(
                snapshotted(configJson(yml(IMAGE, "limits: {timeoutSec: 60, memoryMb: 512}")))).build(42L);

        assertThat(m.runner().image()).isEqualTo(SNAP_IMAGE);
        assertThat(m.runner().limits().timeoutSec()).isEqualTo(60);
        assertThat(m.runner().limits().memoryMb()).isEqualTo(512);
        assertThat(m.runner().limits().pids()).isEqualTo(64);
        assertThat(m.suites()).extracting(ManifestSuite::timeoutSeconds).containsOnly(60);
    }

    @Test
    void theImageOfASnapshottedJobIsAlwaysTheRunnerImageColumn() throws Exception {
        final ManifestInputs inputs = new ManifestInputs(42L, "java21-junit", "template/tests/generated",
                configJson(YML_WITHOUT_IMAGE), IMAGE, SNAPSHOT);

        final GradingManifest m = useCaseThatForbidsTheCatalog(inputs).build(42L);

        assertThat(m.runner().image()).isEqualTo(IMAGE);
        assertThat(m.runner().limits().pids()).isEqualTo(64);
    }

    @Test
    void aSnapshottedJobWithoutRunnerImageIsUnavailable() throws Exception {
        final ManifestInputs inputs = new ManifestInputs(42L, "java21-junit", "template/tests/generated",
                configJson(YML_WITHOUT_IMAGE), null, SNAPSHOT);

        assertThatThrownBy(() -> useCaseThatForbidsTheCatalog(inputs).build(42L))
                .isInstanceOf(ManifestUnavailableException.class)
                .hasMessageContaining("runner_image");
    }
}
