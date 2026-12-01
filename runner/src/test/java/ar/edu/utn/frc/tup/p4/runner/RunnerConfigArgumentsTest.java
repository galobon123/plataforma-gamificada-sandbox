package ar.edu.utn.frc.tup.p4.runner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The runner is launched by the agent, but its arguments cross a process boundary: every value that is repeated,
 * missing, out of range or that makes two directories overlap must be refused with a message naming the flag.
 */
@SuppressWarnings("PMD.CommentSize")
class RunnerConfigArgumentsTest {

    private static final List<String> REQUIRED_FLAGS =
            List.of("--student", "--suites", "--output", "--output-base", "--work", "--libs");

    @TempDir
    Path base;

    private Path lib() throws IOException {
        return Files.createDirectories(base.resolve("lib"));
    }

    private List<String> required() throws IOException {
        return new ArrayList<>(List.of(
                "--student", base.resolve("student").toString(),
                "--suites", base.resolve("suites.json").toString(),
                "--output", base.resolve("out/results").toString(),
                "--output-base", base.resolve("out").toString(),
                "--work", base.resolve("work").toString(),
                "--libs", lib().toString()));
    }

    private RunnerConfig parse(String... extra) throws IOException {
        List<String> all = required();
        all.addAll(List.of(extra));
        return RunnerConfig.parse(all.toArray(String[]::new), Map.of(), message -> { });
    }

    private RunnerConfig parseWith(String flag, String value) throws IOException {
        List<String> all = required();
        all.set(all.indexOf(flag) + 1, value);
        return RunnerConfig.parse(all.toArray(String[]::new), Map.of(), message -> { });
    }

    @Test
    void everyFlagRefusesToBeRepeatedEvenWithTheSameValue() throws IOException {
        for (String flag : REQUIRED_FLAGS) {
            List<String> all = required();
            all.addAll(List.of(flag, all.get(all.indexOf(flag) + 1)));
            assertThatThrownBy(() -> RunnerConfig.parse(all.toArray(String[]::new)))
                    .as(flag).isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Repeated " + flag);
        }
        for (String[] repeated : new String[][] {
                {"--expect-memory-mb", "512"}, {"--expect-pids", "64"}, {"--expect-cpus", "1.5"}}) {
            assertThatThrownBy(() -> parse(repeated[0], repeated[1], repeated[0], repeated[1]))
                    .as(repeated[0]).isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Repeated " + repeated[0]);
        }
    }

    @Test
    void whenTheTotalTimeoutIsRepeatedTheLastValueWinsAsTheCliContractSays() throws IOException {
        assertThat(parse("--total-timeout-seconds", "10", "--total-timeout-seconds", "20").totalTimeoutSeconds())
                .isEqualTo(20);
        assertThatThrownBy(() -> parse("--total-timeout-seconds", "10", "--total-timeout-seconds", "0"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("--total-timeout-seconds");
    }

    @Test
    void aFlagAtTheEndWithoutItsValueIsRefused() {
        for (String flag : List.of("--total-timeout-seconds", "--expect-memory-mb", "--expect-pids",
                "--expect-cpus")) {
            assertThatThrownBy(() -> parse(flag)).as(flag).isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Missing value for " + flag);
        }
        assertThatThrownBy(() -> RunnerConfig.parse(new String[] {"--student"}))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("Missing value for --student");
    }

    @Test
    void anEmptyValueIsRefusedForPathsAndLibs() {
        for (String flag : REQUIRED_FLAGS) {
            assertThatThrownBy(() -> parseWith(flag, "")).as(flag).isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Empty value for " + flag);
        }
    }

    @Test
    void everyRequiredFlagIsReportedByName() throws IOException {
        for (String flag : REQUIRED_FLAGS) {
            List<String> all = required();
            int at = all.indexOf(flag);
            all.remove(at);
            all.remove(at);
            assertThatThrownBy(() -> RunnerConfig.parse(all.toArray(String[]::new)))
                    .as(flag).isInstanceOf(IllegalArgumentException.class).hasMessage("Missing " + flag);
        }
    }

    @Test
    void anUnknownArgumentIsRefusedWithItsText() {
        assertThatThrownBy(() -> parse("--total-timeout", "5"))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("Unknown argument: --total-timeout");
        assertThatThrownBy(() -> RunnerConfig.parse(new String[] {"student"}))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("Unknown argument: student");
    }

    @Test
    void theTotalTimeoutAcceptsOnlyWholeSecondsBetweenOneAndADay() throws IOException {
        assertThat(parse().totalTimeoutSeconds()).isEqualTo(RunnerConfig.DEFAULT_TOTAL_TIMEOUT_SECONDS);
        assertThat(parse("--total-timeout-seconds", "1").totalTimeoutSeconds()).isEqualTo(1);
        assertThat(parse("--total-timeout-seconds", "86400").totalTimeoutSeconds()).isEqualTo(86400);
        for (String bad : List.of("0", "-1", "86401", "2147483648", "1.5", "abc", " 5", "5s")) {
            assertThatThrownBy(() -> parse("--total-timeout-seconds", bad)).as(bad)
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("--total-timeout-seconds");
        }
    }

    @Test
    void expectedMemoryIsConvertedToBytesAndBoundedAtBothEnds() throws IOException {
        assertThat(parse("--expect-memory-mb", "1").expectedLimits().memoryBytes()).contains(1024L * 1024L);
        assertThat(parse("--expect-memory-mb", "65536").expectedLimits().memoryBytes())
                .contains(65536L * 1024L * 1024L);
        for (String bad : List.of("0", "-1", "65537", "9223372036854775807", "1.5", "x")) {
            assertThatThrownBy(() -> parse("--expect-memory-mb", bad)).as(bad)
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("--expect-memory-mb");
        }
    }

    @Test
    void expectedPidsAreBoundedAtBothEnds() throws IOException {
        assertThat(parse("--expect-pids", "1").expectedLimits().pids()).contains(1L);
        assertThat(parse("--expect-pids", "1048576").expectedLimits().pids()).contains(1048576L);
        for (String bad : List.of("0", "-1", "1048577", "1e3", "x")) {
            assertThatThrownBy(() -> parse("--expect-pids", bad)).as(bad)
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("--expect-pids");
        }
    }

    @Test
    void expectedCpusMustBeAFinitePositiveNumberUpToTheLimit() throws IOException {
        assertThat(parse("--expect-cpus", "0.5").expectedLimits().cpus()).contains(0.5);
        assertThat(parse("--expect-cpus", "1024").expectedLimits().cpus()).contains(1024.0);
        for (String bad : List.of("0", "-0.5", "1024.5", "NaN", "Infinity", "-Infinity", "x")) {
            assertThatThrownBy(() -> parse("--expect-cpus", bad)).as(bad)
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("--expect-cpus");
        }
    }

    @Test
    void outputWorkAndStudentCannotContainEachOtherInAnyDirection() throws IOException {
        Path root = base.resolve("tree");
        List<String[]> overlaps = List.of(
                new String[] {"--output", root.resolve("work/sub").toString(), "--work", root.resolve("work").toString()},
                new String[] {"--output", root.resolve("o").toString(), "--work", root.resolve("o/w").toString()},
                new String[] {"--output", root.resolve("student/o").toString(),
                    "--student", root.resolve("student").toString()},
                new String[] {"--output", root.resolve("o").toString(), "--student", root.resolve("o/s").toString()},
                new String[] {"--work", root.resolve("student/w").toString(),
                    "--student", root.resolve("student").toString()},
                new String[] {"--work", root.resolve("w").toString(), "--student", root.resolve("w/s").toString()},
                new String[] {"--work", root.resolve("same").toString(), "--student", root.resolve("same").toString()});
        for (String[] pair : overlaps) {
            List<String> all = required();
            all.set(all.indexOf(pair[0]) + 1, pair[1]);
            all.set(all.indexOf(pair[2]) + 1, pair[3]);
            assertThatThrownBy(() -> RunnerConfig.parse(all.toArray(String[]::new)))
                    .as(String.join(" ", pair)).isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("cannot overlap");
        }
    }

    @Test
    void aDotDotSegmentCannotHideAnOverlap() {
        String sneaky = base.resolve("work/../work/inner").toString();

        assertThatThrownBy(() -> parseWith("--output", sneaky))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("--output and --work cannot overlap");
    }

    @Test
    void siblingDirectoriesWithASharedNamePrefixAreNotAnOverlap() throws IOException {
        List<String> all = required();
        all.set(all.indexOf("--work") + 1, base.resolve("out2").toString());

        RunnerConfig config = RunnerConfig.parse(all.toArray(String[]::new));

        assertThat(config.workDir()).isEqualTo(base.resolve("out2"));
    }

    @Test
    void theClasspathEntriesMustBeNonEmptyAbsoluteAndOutsideStudentAndWork() throws IOException {
        String lib = lib().toString();
        assertThatThrownBy(() -> parseWith("--libs", lib + File.pathSeparator))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("Empty classpath entry");
        assertThatThrownBy(() -> parseWith("--libs", File.pathSeparator + lib))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("Empty classpath entry");
        assertThatThrownBy(() -> parseWith("--libs", lib + File.pathSeparator + "relative/x.jar"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Classpath entry must be absolute: relative/x.jar");
        String insideWork = base.resolve("work/evil.jar").toString();
        assertThatThrownBy(() -> parseWith("--libs", lib + File.pathSeparator + insideWork))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("inside --student or --work");
        String viaDotDot = base.resolve("lib/../student/evil.jar").toString();
        assertThatThrownBy(() -> parseWith("--libs", viaDotDot))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("inside --student or --work");
    }

    @Test
    void aSymbolicLinkIntoTheStudentDirectoryIsResolvedBeforeTheClasspathCheck() throws IOException {
        Path student = Files.createDirectories(base.resolve("student"));
        Path link = base.resolve("lib/link");
        try {
            Files.createDirectories(base.resolve("lib"));
            Files.createSymbolicLink(link, student);
        } catch (UnsupportedOperationException | IOException e) {
            Assumptions.abort("symbolic links are not available: " + e.getMessage());
        }

        assertThatThrownBy(() -> parseWith("--libs", link.toString()))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("inside --student or --work");
    }
}
