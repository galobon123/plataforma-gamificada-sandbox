package ar.edu.utn.frc.tup.p4.agent.run;

import ar.edu.utn.frc.tup.p4.agent.RunnerOutcome;
import ar.edu.utn.frc.tup.p4.agent.result.Evidence;
import ar.edu.utn.frc.tup.p4.sqlcontract.*;
import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.command.ListContainersCmd;
import com.github.dockerjava.api.command.RemoveContainerCmd;
import com.github.dockerjava.api.exception.NotFoundException;
import com.github.dockerjava.api.model.Container;
import com.github.dockerjava.transport.DockerHttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SqlContainerExecutorTest {
    @ParameterizedTest
    @ValueSource(longs = {999, 1000, 1001, 30000})
    void derivesBothContainerAndScriptDeadlinesFromTheActualDispatchedInput(long budget) {
        UUID lease = UUID.randomUUID();
        var input = new SqlOperationInput(1, UUID.randomUUID(), SqlOperation.GRADE, "a".repeat(64), "b".repeat(64),
                "attempt:version", SqlOperationInput.ENGINE_VERSION,
                SqlJson.MAPPER.valueToTree(Map.of("datasets", List.of(Map.of("id", "visible")))), "SELECT 1",
                new SqlExecutionLimits(1000, 2000, budget, 1000, 20000, 1000));
        AtomicReference<SupervisedJob> sent = new AtomicReference<>();
        AtomicReference<byte[]> payload = new AtomicReference<>();
        ContainerRunner lifecycle = new ContainerRunner() {
            @Override
            public RunnerRun run(RunnerJob job, byte[] bytes) throws RunException {
                throw new RunException("wrong lifecycle");
            }
            @Override
            public RunnerRun runSupervised(SupervisedJob job, byte[] bytes) throws RunException {
                sent.set(job);
                payload.set(bytes);
                throw new RunException("captured dispatch");
            }
        };
        assertThatThrownBy(() -> new SqlContainerExecutor(lifecycle).execute(input, "fixture/sql@sha256:" + "a".repeat(64), lease))
                .isInstanceOf(RunException.class).hasMessage("captured dispatch");
        int seconds = (int) Math.ceil(budget / 1000.0) + 5;
        assertThat(sent.get().limits().timeoutSec()).isEqualTo(seconds);
        assertThat(sent.get().hint()).isEqualTo("sql-" + lease);
        assertThat(sent.get().limits().memoryMb()).isEqualTo(512);
        String wire = new String(payload.get(), StandardCharsets.UTF_8);
        assertThat(wire).contains("timeout --kill-after=1s " + seconds + "s java", "-Duser.timezone=UTC",
                "sql-request.json", SqlJson.MAPPER.writeValueAsString(input));
    }

    @ParameterizedTest
    @ValueSource(ints = {43, 44, 45, 70})
    void aContainerThatDidNotFinishCleanlyIsAnInfrastructureFailureNeverAReport(int exitCode) {
        ContainerRunner lifecycle = new ContainerRunner() {
            @Override
            public RunnerRun run(RunnerJob job, byte[] bytes) throws RunException {
                throw new RunException("wrong lifecycle");
            }
            @Override
            public RunnerRun runSupervised(SupervisedJob job, byte[] bytes) {
                return new RunnerRun(new RunnerOutcome.Exited(exitCode), new Evidence("", "", false));
            }
        };
        var input = new SqlOperationInput(1, UUID.randomUUID(), SqlOperation.CERTIFY, "a".repeat(64), "b".repeat(64),
                "certify", SqlOperationInput.ENGINE_VERSION,
                SqlJson.MAPPER.valueToTree(Map.of("datasets", List.of(Map.of("id", "visible")))), null,
                new SqlExecutionLimits(1000, 2000, 3000, 10, 100, 100));
        assertThatThrownBy(() -> new SqlContainerExecutor(lifecycle).execute(input, "fixture/sql@sha256:" + "a".repeat(64)))
                .isInstanceOf(RunException.class).hasMessage("SQL container did not finish successfully: exit " + exitCode);
    }

    @ParameterizedTest
    @ValueSource(ints = {43, 44, 45})
    void aStudentRunThatBlowsItsMemoryTimeOrCpuBudgetIsALimitReportNotInfrastructure(int exitCode) throws Exception {
        for (SqlOperation purpose : List.of(SqlOperation.GRADE, SqlOperation.PREVIEW)) {
            var input = new SqlOperationInput(1, UUID.randomUUID(), purpose, "a".repeat(64), "b".repeat(64),
                    "attempt:version", SqlOperationInput.ENGINE_VERSION,
                    SqlJson.MAPPER.valueToTree(Map.of("datasets", List.of(Map.of("id", "visible")))), "SELECT 1",
                    new SqlExecutionLimits(1000, 2000, 3000, 10, 100, 100));
            var result = new SqlContainerExecutor(exiting(new RunnerOutcome.Exited(exitCode)))
                    .execute(input, "fixture/sql@sha256:" + "a".repeat(64));
            assertThat(result.status()).isEqualTo(SqlOperationResult.Status.LIMIT_EXCEEDED);
            assertThat(result.belongsTo(input)).isTrue();
            SqlReportGuard.requireValid(input, result);
        }
    }

    @Test
    void aStudentRunKilledByTheKernelForMemoryIsALimitReportButAnyOtherExitStaysInfrastructure() throws Exception {
        var input = new SqlOperationInput(1, UUID.randomUUID(), SqlOperation.GRADE, "a".repeat(64), "b".repeat(64),
                "attempt:version", SqlOperationInput.ENGINE_VERSION,
                SqlJson.MAPPER.valueToTree(Map.of("datasets", List.of(Map.of("id", "visible")))), "SELECT 1",
                new SqlExecutionLimits(1000, 2000, 3000, 10, 100, 100));
        assertThat(new SqlContainerExecutor(exiting(new RunnerOutcome.OomKilled()))
                .execute(input, "fixture/sql@sha256:" + "a".repeat(64)).status())
                .isEqualTo(SqlOperationResult.Status.LIMIT_EXCEEDED);
        assertThatThrownBy(() -> new SqlContainerExecutor(exiting(new RunnerOutcome.Exited(70)))
                .execute(input, "fixture/sql@sha256:" + "a".repeat(64))).isInstanceOf(RunException.class);
    }

    private static ContainerRunner exiting(RunnerOutcome outcome) {
        return new ContainerRunner() {
            @Override
            public RunnerRun run(RunnerJob job, byte[] bytes) throws RunException {
                throw new RunException("wrong lifecycle");
            }
            @Override
            public RunnerRun runSupervised(SupervisedJob job, byte[] bytes) {
                return new RunnerRun(outcome, new Evidence("", "", false));
            }
        };
    }

    @Test
    void aContainerStoppedByTheLifecycleNamesHowItEndedWithoutAnyOutputOfTheRun() {
        var input = new SqlOperationInput(1, UUID.randomUUID(), SqlOperation.CERTIFY, "a".repeat(64), "b".repeat(64),
                "certify", SqlOperationInput.ENGINE_VERSION,
                SqlJson.MAPPER.valueToTree(Map.of("datasets", List.of(Map.of("id", "visible")))), null,
                new SqlExecutionLimits(1000, 2000, 3000, 10, 100, 100));
        Map<RunnerOutcome, String> endings = Map.of(new RunnerOutcome.TimedOut(), "timed out",
                new RunnerOutcome.OomKilled(), "killed out of memory");
        endings.forEach((outcome, described) -> {
            ContainerRunner lifecycle = new ContainerRunner() {
                @Override
                public RunnerRun run(RunnerJob job, byte[] bytes) throws RunException {
                    throw new RunException("wrong lifecycle");
                }
                @Override
                public RunnerRun runSupervised(SupervisedJob job, byte[] bytes) {
                    return new RunnerRun(outcome, new Evidence("SELECT secret FROM hidden", "", false));
                }
            };
            assertThatThrownBy(() -> new SqlContainerExecutor(lifecycle).execute(input, "fixture/sql@sha256:" + "a".repeat(64)))
                    .isInstanceOf(RunException.class).hasMessage("SQL container did not finish successfully: " + described);
        });
    }

    @Test
    void theRunnerJvmOwnOutOfMemoryExitIsReportedAsMemoryNotAsAMissingReport() throws Exception {
        AtomicReference<byte[]> payload = new AtomicReference<>();
        ContainerRunner lifecycle = new ContainerRunner() {
            @Override
            public RunnerRun run(RunnerJob job, byte[] bytes) throws RunException {
                throw new RunException("wrong lifecycle");
            }
            @Override
            public RunnerRun runSupervised(SupervisedJob job, byte[] bytes) throws RunException {
                payload.set(bytes);
                throw new RunException("captured dispatch");
            }
        };
        var input = new SqlOperationInput(1, UUID.randomUUID(), SqlOperation.CERTIFY, "a".repeat(64), "b".repeat(64),
                "certify", SqlOperationInput.ENGINE_VERSION,
                SqlJson.MAPPER.valueToTree(Map.of("datasets", List.of(Map.of("id", "visible")))), null,
                new SqlExecutionLimits(1000, 2000, 3000, 10, 100, 100));
        assertThatThrownBy(() -> new SqlContainerExecutor(lifecycle).execute(input, "fixture/sql@sha256:" + "a".repeat(64)))
                .hasMessage("captured dispatch");
        String wire = new String(payload.get(), StandardCharsets.UTF_8);
        assertThat(wire).contains("-XX:+ExitOnOutOfMemoryError", "[ \"$rc\" -eq 3 ] && exit 43");
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"status\":\"COMPLETED\",\"body\":{\"run\":{\"rows\":[[\"ana.secret@example.com\"",
            "{\"schema_version\":1,\"operation_id\":\"00000000-0000-0000-0000-000000000000\",\"engine_version\":"
                    + "\"h2-2.4.240-mssql-v1\",\"exercise_snapshot\":\"ana.secret@example.com\",\"response_snapshot\":\"x\","
                    + "\"status\":\"COMPLETED\",\"body\":{}}"})
    void aCorruptOrForeignReportIsRefusedWithoutRepeatingAnyOfIt(String report) {
        var input = certification();
        assertThatThrownBy(() -> new SqlContainerExecutor(replying("FINISHED", report)).execute(input,
                "fixture/sql@sha256:" + "a".repeat(64)))
                .isInstanceOf(RunException.class)
                .hasMessageStartingWith("SQL report is not a complete correlated result (")
                .hasMessageNotContaining("ana.secret");
    }

    @Test
    void anUnrecognizedSupervisorVerdictIsNotRepeatedIntoTheFailure() {
        assertThatThrownBy(() -> new SqlContainerExecutor(replying("<img src=x>", "{}")).execute(certification(),
                "fixture/sql@sha256:" + "a".repeat(64)))
                .isInstanceOf(RunException.class)
                .hasMessage("SQL supervisor did not supply a complete report: unrecognized");
        assertThatThrownBy(() -> new SqlContainerExecutor(replying("WALL_LIMIT", "{}")).execute(certification(),
                "fixture/sql@sha256:" + "a".repeat(64)))
                .hasMessage("SQL supervisor did not supply a complete report: WALL_LIMIT");
    }

    private static SqlOperationInput certification() {
        return new SqlOperationInput(1, UUID.randomUUID(), SqlOperation.CERTIFY, "a".repeat(64), "b".repeat(64),
                "certify", SqlOperationInput.ENGINE_VERSION,
                SqlJson.MAPPER.valueToTree(Map.of("datasets", List.of(Map.of("id", "visible")))), null,
                new SqlExecutionLimits(1000, 2000, 3000, 10, 100, 100));
    }

    // A container that exits 0 with a supervisor envelope framed by the nonce it was sent, carrying the given report.
    private static ContainerRunner replying(String result, String report) {
        return new ContainerRunner() {
            @Override
            public RunnerRun run(RunnerJob job, byte[] bytes) throws RunException {
                throw new RunException("wrong lifecycle");
            }
            @Override
            public RunnerRun runSupervised(SupervisedJob job, byte[] bytes) {
                String nonce = new String(bytes, StandardCharsets.UTF_8).lines().findFirst().orElseThrow();
                String json = "{\"schema\":\"sandbox.layer1/v3\",\"result\":\"" + result + "\",\"detail\":\"detail\","
                        + "\"toolExitCode\":0,\"survivingProcesses\":0,\"resources\":{\"evalMs\":1,\"cpuEvalMs\":1},"
                        + "\"reportsTarGzB64\":\"" + SupervisedFixtures.reportsTarGzB64("sql-result.json", report) + "\","
                        + "\"stdoutB64\":\"\",\"stderrB64\":\"\",\"truncated\":false}";
                return new RunnerRun(new RunnerOutcome.Exited(0), new Evidence("---SANDBOX-" + nonce + "-INICIO---\n"
                        + json + "\n---SANDBOX-" + nonce + "-FIN---\n", "", false));
            }
        };
    }

    @Test
    void theOrphanSweepRemovesOnlyOldSqlGenerationsAndToleratesConcurrentRemoval() {
        Instant now = Instant.parse("2026-10-28T12:00:00Z");
        long old = now.minusSeconds(91).getEpochSecond();
        DockerClient control = mock(DockerClient.class);
        ListContainersCmd list = mock(ListContainersCmd.class);
        when(control.listContainersCmd()).thenReturn(list);
        when(list.withShowAll(anyBoolean())).thenReturn(list);
        when(list.withLabelFilter(any(Map.class))).thenReturn(list);
        List<Container> listed = List.of(container("orphan", "sql-" + UUID.randomUUID(), old),
                container("raced", "sql-" + UUID.randomUUID(), old),
                container("young", "sql-" + UUID.randomUUID(), now.minusSeconds(30).getEpochSecond()),
                container("grader", "grader-job-17", old), container("unlabelled", null, old));
        when(list.exec()).thenReturn(listed);
        RemoveContainerCmd orphan = removal(control, "orphan");
        RemoveContainerCmd raced = removal(control, "raced");
        when(raced.exec()).thenThrow(new NotFoundException("already removed"));
        var engine = new DockerEngine(control, mock(DockerClient.class), mock(DockerHttpClient.class));

        assertThat(SqlContainerExecutor.cleanOrphans(engine, now)).isEqualTo(1);
        verify(orphan).exec();
        verify(control, never()).removeContainerCmd("young");
        verify(control, never()).removeContainerCmd("grader");
        verify(control, never()).removeContainerCmd("unlabelled");
    }

    private static Container container(String id, String hint, long created) {
        Container container = mock(Container.class);
        Map<String, String> labels = new HashMap<>();
        labels.put(RunnerSpec.COMPONENT_LABEL, RunnerSpec.COMPONENT);
        if (hint != null) {
            labels.put(RunnerSpec.JOB_LABEL, hint);
        }
        when(container.getId()).thenReturn(id);
        when(container.getLabels()).thenReturn(labels);
        when(container.getCreated()).thenReturn(created);
        return container;
    }

    private static RemoveContainerCmd removal(DockerClient control, String id) {
        RemoveContainerCmd command = mock(RemoveContainerCmd.class);
        when(command.withForce(anyBoolean())).thenReturn(command);
        when(command.withRemoveVolumes(anyBoolean())).thenReturn(command);
        when(control.removeContainerCmd(id)).thenReturn(command);
        return command;
    }
}
