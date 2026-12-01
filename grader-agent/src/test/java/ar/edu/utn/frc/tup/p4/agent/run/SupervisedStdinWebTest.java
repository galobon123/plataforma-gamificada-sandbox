package ar.edu.utn.frc.tup.p4.agent.run;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/** The web service runner script the agent sends: it must keep the single-container, loopback-only contract. */
class SupervisedStdinWebTest {

    private static String web() throws RunException {
        return new String(SupervisedStdin.runner(SupervisedJob.RuntimeKind.DOTNET_WEB), StandardCharsets.UTF_8);
    }

    @Test
    void isADifferentScriptFromTheConsoleRunner() throws RunException {
        assertThat(SupervisedStdin.runner(SupervisedJob.RuntimeKind.DOTNET_WEB))
                .isNotEqualTo(SupervisedStdin.runner(SupervisedJob.RuntimeKind.DOTNET));
        assertThat(web()).startsWith("#!/usr/bin/env bash").doesNotContain("\r");
    }

    @Test
    void leavesTheTrustedVerdictsForCompilationAndReadiness() throws RunException {
        assertThat(web()).contains("verdict 81").contains("verdict 82").contains("verdict 83");
    }

    @Test
    void stopsTheServiceOnEveryExitPath() throws RunException {
        assertThat(web()).contains("trap finish EXIT").contains("trap 'exit 143' TERM")
                .contains("kill -TERM -- \"-$pid\"").contains("kill -KILL -- \"-$pid\"");
    }

    @Test
    void usesLoopbackOnlyAndNoDockerOrNetworkTools() throws RunException {
        String script = web();

        assertThat(script).contains("host=127.0.0.1").contains("/dev/tcp/$host/$port")
                .doesNotContain("0.0.0.0").doesNotContain("curl").doesNotContain("docker").doesNotContain("wget");
    }

    @Test
    void neverTakesTheProjectOfTheStudent() throws RunException {
        assertThat(web()).contains("write_service_project").contains("WebExercise.csproj")
                .contains("restore-service 42 dotnet restore \"$service_project\" --locked-mode")
                .doesNotContain("Microsoft.NET.Sdk.Web").doesNotContain("PackageReference");
    }
}
