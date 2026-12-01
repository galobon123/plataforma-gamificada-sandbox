package ar.edu.utn.frc.tup.p4.agent.run;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import static org.assertj.core.api.Assertions.assertThat;

/** Exercises the actual runner phase function with GNU timeout and real POSIX signals. */
@EnabledOnOs(OS.LINUX)
class DotnetPhaseTest {
    @TempDir
    private Path scratch;

    @ParameterizedTest
    @ValueSource(strings = {"restore", "build", "test"})
    void aForceKilledExpiredPhaseIsWallTimeoutRatherThanOom(String name) throws Exception {
        var process = phase(name, 2, "trap '' TERM; while :; do sleep 1; done");
        assertThat(process.waitFor(15, TimeUnit.SECONDS)).isTrue();
        assertThat(process.exitValue()).isEqualTo(name.equals("test") ? 45 : 42);
        assertThat(new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8)).contains("exit_code=137");
    }

    @ParameterizedTest
    @CsvSource({"KILL,43,137", "XCPU,44,152"})
    void resourceSignalsBeforeTheDeadlineKeepTheirResourceClassification(String signal, int expected, int exit) throws Exception {
        var process = phase("build", 10, "kill -s " + signal + " $$");
        assertThat(process.waitFor(15, TimeUnit.SECONDS)).isTrue();
        assertThat(process.exitValue()).isEqualTo(expected);
        assertThat(new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8)).contains("exit_code=" + exit);
    }

    private Process phase(String name, int seconds, String command) throws Exception {
        String runner = new String(SupervisedStdin.runner(SupervisedJob.RuntimeKind.DOTNET), StandardCharsets.UTF_8);
        String function = runner.substring(runner.indexOf("phase() {"), runner.indexOf("project_failure() {"));
        String script = "set -uo pipefail\nulimit -c 0\ndeadline=$((SECONDS + " + seconds + "))\n" + function
                + "\nphase " + name + " " + (name.equals("test") ? 45 : 42) + " bash -c \"$1\"\n";
        ProcessBuilder builder = new ProcessBuilder("bash", "-c", script, "phase-test", command).redirectErrorStream(true);
        builder.environment().put("SANDBOX_TMP", scratch.toString());
        return builder.start();
    }
}
