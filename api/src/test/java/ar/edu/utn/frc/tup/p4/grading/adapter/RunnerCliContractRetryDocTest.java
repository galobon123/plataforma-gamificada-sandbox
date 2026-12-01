package ar.edu.utn.frc.tup.p4.grading.adapter;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Issue #555: the runner CLI contract promised "un solo reintento" that did not exist. It now has to
 * describe the retry the code does (causes in {@link AgentResultStatus}, once per job).
 */
class RunnerCliContractRetryDocTest {

    private static final Path CONTRACT =
            Path.of("..", "doc-sandbox", "arquitectura", "10-contrato-cli-del-runner.md");

    @Test
    @DisplayName("the contract lists the retryable causes, the single retry and the regrade endpoint")
    void contractDescribesTheRetryThatExists() throws IOException {
        final String contract = Files.readString(CONTRACT);

        assertThat(contract).contains("`runner_unavailable`", "`download_failed`", "`result_not_delivered`",
                "`run_folder_unavailable`", "`wall_clock_exceeded`", "infra_retry_count", "/regrade");
    }

    @Test
    @DisplayName("the contract no longer promises a retry nobody does")
    void contractDoesNotPromiseAnAgentRetry() throws IOException {
        assertThat(Files.readString(CONTRACT))
                .doesNotContain("el agente no debe reintentar `INFRA_ERROR` en bucle: un solo reintento");
    }
}
