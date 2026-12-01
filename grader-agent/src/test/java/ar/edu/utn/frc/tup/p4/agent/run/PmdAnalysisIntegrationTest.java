package ar.edu.utn.frc.tup.p4.agent.run;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import ar.edu.utn.frc.tup.p4.agent.analysis.AnalysisOutcome;
import ar.edu.utn.frc.tup.p4.agent.analysis.AnalysisResult;
import ar.edu.utn.frc.tup.p4.agent.analysis.PmdAnalysis;
import ar.edu.utn.frc.tup.p4.agent.run.SourceArchive.PreparedInput;
import ar.edu.utn.frc.tup.p4.agent.run.TarFixtures.Builder;
import com.github.dockerjava.api.exception.NotFoundException;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/**
 * The PMD analysis image run for real through the local Docker daemon, over the bundles of {@code bundles/java21-pmd}.
 * Opt-in with {@code -Dsandbox.docker.it=true}; skipped without a daemon or the image.
 *
 * <p>Build the image from the repository root with
 * {@code docker build -t sandbox-java21-pmd:dev -f images/java21-pmd/Dockerfile images/} (another name through
 * {@code -Dgrader.it.pmd.image=...}). A locally built image has no registry digest, so it runs by image id through the
 * package-private path.
 */
@EnabledIfSystemProperty(named = "sandbox.docker.it", matches = "true")
class PmdAnalysisIntegrationTest {

    private static DockerEngine engine;
    private static String imageId;
    private static Path workDir;
    private static Path bundles;

    @BeforeAll
    static void requireDockerAndImage() throws Exception {
        String image = System.getProperty("grader.it.pmd.image", "sandbox-java21-pmd:dev");
        engine = DockerClients.connect();
        try {
            engine.control().pingCmd().exec();
            imageId = engine.control().inspectImageCmd(image).exec().getId();
        } catch (NotFoundException e) {
            assumeTrue(false, "image " + image + " is not built");
        } catch (RuntimeException e) {
            assumeTrue(false, "no Docker daemon: " + e);
        }
        bundles = Path.of("..", "bundles", "java21-pmd").toAbsolutePath().normalize();
        assumeTrue(Files.isDirectory(bundles), "bundles/java21-pmd not found from " + Path.of("").toAbsolutePath());
        workDir = Files.createTempDirectory("grader-agent-pmd-it");
    }

    @AfterAll
    static void cleanUp() throws IOException {
        if (workDir != null) {
            try (Stream<Path> paths = Files.walk(workDir)) {
                paths.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
    }

    /** The bundle as the student's source.tar. */
    private static byte[] tarOf(String bundle) throws IOException {
        Builder tar = new Builder();
        try (Stream<Path> files = Files.walk(bundles.resolve(bundle))) {
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                tar.file(bundles.resolve(bundle).relativize(file).toString(), Files.readAllBytes(file));
            }
        }
        return tar.build();
    }

    private AnalysisResult analyse(String bundle, int maxMethods, int maxClassLines) throws Exception {
        AnalysisSettings settings = new AnalysisSettings(imageId, new RunnerLimits(1, 512, 128, 60), maxMethods,
                maxClassLines, "it-pmd-" + bundle);
        RunnerContainer container = new RunnerContainer(engine, System.err);
        PmdAnalysis analysis = new PmdAnalysis(container::executeAnalysis);
        return analysis.analyse(workDir, new ByteArrayInputStream(tarOf(bundle)), settings);
    }

    @Test
    @Timeout(value = 180, unit = TimeUnit.SECONDS)
    void aCleanBundleScoresOneWithNoFindings() throws Exception {
        AnalysisResult result = analyse("clean", 20, 300);

        assertThat(result.outcome()).as(String.valueOf(result.failure())).isEqualTo(AnalysisOutcome.GRADED);
        assertThat(result.scoreRatio()).hasToString("1.0000");
        assertThat(result.findings()).isEmpty();
        assertThat(result.toolVersion()).isEqualTo("7.10.0");
    }

    @Test
    @Timeout(value = 180, unit = TimeUnit.SECONDS)
    void aGodClassHiddenBehindSuppressionsAndAStudentRulesetIsStillFlagged() throws Exception {
        AnalysisResult result = analyse("god-class-suppressed", 10, 100);

        assertThat(result.outcome()).as(String.valueOf(result.failure())).isEqualTo(AnalysisOutcome.GRADED);
        assertThat(result.scoreRatio()).hasToString("0.0000");
        assertThat(result.findings()).isNotEmpty();
    }

    @Test
    @Timeout(value = 180, unit = TimeUnit.SECONDS)
    void aPlainGodClassNamesTheRulesThatFired() throws Exception {
        AnalysisResult result = analyse("god-class", 10, 100);

        assertThat(result.outcome()).isEqualTo(AnalysisOutcome.GRADED);
        assertThat(result.rules()).containsExactly("ExcessiveClassLength", "GodClass", "TooManyMethods");
        assertThat(result.scoreRatio()).hasToString("0.0000");
    }

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    void aSourceTarWithoutJavaFilesIsATechnicalFailureNotAGrade() throws Exception {
        try (PreparedInput input = SourceArchive.open(workDir)) {
            SourceArchive.fill(input, new ByteArrayInputStream(new Builder().file("README.txt", "hi").build()));
            AnalysisSettings settings = new AnalysisSettings(imageId, new RunnerLimits(1, 512, 128, 60), 20, 300, "it-pmd-none");
            AnalysisResult result = new PmdAnalysis(new RunnerContainer(engine, System.err)::executeAnalysis)
                    .analyse(new AnalysisJob(settings, input.inputDir(), input.outputDir()));

            assertThat(result.outcome()).isEqualTo(AnalysisOutcome.NOT_APPLICABLE);
            assertThat(result.scoreRatio()).isNull();
            assertThat(result.failure()).isNull();
        }
    }
}
