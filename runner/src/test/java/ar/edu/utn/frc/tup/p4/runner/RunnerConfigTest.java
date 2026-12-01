package ar.edu.utn.frc.tup.p4.runner;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SuppressWarnings("PMD.CommentSize")
class RunnerConfigTest {

    @TempDir
    Path base;

    private String[] args(String... extra) throws Exception {
        Path lib = Files.createDirectories(base.resolve("lib"));
        List<String> all = new ArrayList<>(List.of(
                "--student", base.resolve("student").toString(),
                "--suites", base.resolve("suites.json").toString(),
                "--output", base.resolve("out/results").toString(),
                "--output-base", base.resolve("out").toString(),
                "--work", base.resolve("work").toString(),
                "--libs", lib.toAbsolutePath().toString()));
        all.addAll(List.of(extra));
        return all.toArray(String[]::new);
    }

    @Test
    void suiteHeapDefaultsToTheOldFixedBudget() throws Exception {
        assertThat(RunnerConfig.parse(args(), Map.of(), message -> { }).suiteHeapMb()).isEqualTo(256);
    }

    @Test
    void suiteHeapIsTakenFromTheFlag() throws Exception {
        assertThat(RunnerConfig.parse(args("--suite-heap-mb", "864"), Map.of(), message -> { }).suiteHeapMb())
                .isEqualTo(864);
    }

    @Test
    void suiteHeapIsTakenFromTheEnvironmentWhenTheFlagIsAbsent() throws Exception {
        List<String> warnings = new ArrayList<>();

        RunnerConfig config = RunnerConfig.parse(args(), Map.of("SUITE_HEAP_MB", "864"), warnings::add);

        assertThat(config.suiteHeapMb()).isEqualTo(864);
        assertThat(warnings).isEmpty();
    }

    @Test
    void theFlagWinsOverTheEnvironment() throws Exception {
        RunnerConfig config = RunnerConfig.parse(args("--suite-heap-mb", "96"), Map.of("SUITE_HEAP_MB", "864"),
                message -> { });

        assertThat(config.suiteHeapMb()).isEqualTo(96);
    }

    @Test
    void anInvalidEnvironmentValueFallsBackToTheDefaultWithAWarning() throws Exception {
        for (String bad : List.of("abc", "", "0", "15", "65537", "-1", "1.5")) {
            List<String> warnings = new ArrayList<>();

            RunnerConfig config = RunnerConfig.parse(args(), Map.of("SUITE_HEAP_MB", bad), warnings::add);

            assertThat(config.suiteHeapMb()).as(bad).isEqualTo(256);
            assertThat(warnings).as(bad).hasSize(1);
            assertThat(warnings.get(0)).contains("SUITE_HEAP_MB");
        }
    }

    @Test
    void suiteHeapMustBeAnIntegerInRange() {
        for (String bad : List.of("abc", "0", "-5", "15", "65537", "2.5")) {
            assertThatThrownBy(() -> RunnerConfig.parse(args("--suite-heap-mb", bad)))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("--suite-heap-mb");
        }
    }

    @Test
    void suiteHeapCannotBeRepeatedOrMissingItsValue() {
        assertThatThrownBy(() -> RunnerConfig.parse(args("--suite-heap-mb", "64", "--suite-heap-mb", "128")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Repeated --suite-heap-mb");
        assertThatThrownBy(() -> RunnerConfig.parse(args("--suite-heap-mb")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Missing value for --suite-heap-mb");
    }
}
