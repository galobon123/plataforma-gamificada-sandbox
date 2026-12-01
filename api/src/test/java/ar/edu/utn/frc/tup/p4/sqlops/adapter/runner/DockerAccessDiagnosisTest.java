package ar.edu.utn.frc.tup.p4.sqlops.adapter.runner;

import ar.edu.utn.frc.tup.p4.agent.run.RunException;
import com.github.dockerjava.api.exception.DockerException;
import java.io.UncheckedIOException;
import java.net.ConnectException;
import java.net.SocketException;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class DockerAccessDiagnosisTest {
    private static final String CREATE = "docker daemon call failed: create";

    @Test
    void anUnreachableSocketSaysWhichEndpointWasTriedAndWhatTheWorkerNeeds() {
        RunException failure = new RunException(CREATE, new UncheckedIOException(new SocketException("No such file")));

        String text = DockerAccessDiagnosis.describe(failure, null);

        assertThat(text).startsWith(CREATE).contains("DOCKER_HOST=unset (default unix:///var/run/docker.sock)",
                "Docker proxy socket mounted", "APP_SQL_WORKER_ENABLED=false");
    }

    @Test
    void theConfiguredEndpointIsNamedWhenItIsSet() {
        RunException failure = new RunException(CREATE, new RuntimeException(new ConnectException("refused")));

        assertThat(DockerAccessDiagnosis.describe(failure, "unix:///socket/docker.sock"))
                .contains("DOCKER_HOST=unix:///socket/docker.sock");
    }

    @Test
    void aProxyRefusalNamesTheAllowListInsteadOfTheSocket() {
        RunException failure = new RunException(CREATE, new DockerException("403 Forbidden quoted by the proxy", 403));

        String text = DockerAccessDiagnosis.describe(failure, "unix:///socket/docker.sock");

        assertThat(text).contains("HTTP 403", "allow-list", "list").doesNotContain("quoted by the proxy");
    }

    @Test
    void anImageTheHostDoesNotHaveSaysToPullTheExactDigest() {
        RunException failure = new RunException(CREATE, new com.github.dockerjava.api.exception.NotFoundException("no such image"));

        assertThat(DockerAccessDiagnosis.describe(failure, null)).contains("docker pull", "APP_SQL_IMAGE")
                .doesNotContain("no such image");
    }

    @Test
    void aDaemonCallThatFailedForAnotherReasonPointsAtTheProxy() {
        RunException failure = new RunException(CREATE, new IllegalStateException("odd"));

        assertThat(DockerAccessDiagnosis.describe(failure, "")).contains("check that the Docker proxy");
    }

    @Test
    void aContainerThatRanAndFailedIsNotBlamedOnDockerAccess() {
        RunException failure = new RunException("SQL container did not finish successfully: exit 70");

        assertThat(DockerAccessDiagnosis.describe(failure, null))
                .isEqualTo("SQL container did not finish successfully: exit 70");
    }

    @Test
    void anUnexpectedExceptionIsReportedByClassOnlyBecauseItsMessageMayQuoteData() {
        assertThat(DockerAccessDiagnosis.describe(new IllegalStateException("row ana.secret@example.com"), null))
                .isEqualTo("IllegalStateException");
    }
}
