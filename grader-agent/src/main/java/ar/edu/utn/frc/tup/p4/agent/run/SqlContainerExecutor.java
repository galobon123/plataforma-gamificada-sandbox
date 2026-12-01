package ar.edu.utn.frc.tup.p4.agent.run;

import ar.edu.utn.frc.tup.p4.agent.RunnerOutcome;
import ar.edu.utn.frc.tup.p4.sqlcontract.SqlJson;
import ar.edu.utn.frc.tup.p4.sqlcontract.SqlOperation;
import ar.edu.utn.frc.tup.p4.sqlcontract.SqlOperationInput;
import ar.edu.utn.frc.tup.p4.sqlcontract.SqlOperationResult;
import ar.edu.utn.frc.tup.p4.sqlcontract.SqlReportGuard;
import java.nio.charset.StandardCharsets;
import tools.jackson.core.JacksonException;
import java.util.Map;
import java.time.Instant;
import java.util.UUID;

/** SQL adapter over the existing supervised container lifecycle; contains no JDBC engine. */
public final class SqlContainerExecutor {
    /** Milliseconds per second. */
    private static final int MILLIS_PER_SECOND = 1000;
    /** JVM startup and report serialization allowance. */
    private static final int LIFECYCLE_SECONDS = 5;
    /** Container memory ceiling. */
    private static final int MEMORY_MB = 512;
    /** Process ceiling. */
    private static final int PIDS = 128;
    /** Older than the maximum run and worker lease. */
    private static final int ORPHAN_SECONDS = 90;
    /** The script is trusted and ships with the agent, never with exercise material. Exit codes follow the
     * supervisor's: 45 wall time, 43 memory (a kill, or the JVM's own exit 3 from ExitOnOutOfMemoryError), 44 CPU,
     * 70 a run that ended without a report. */
    private static final String SCRIPT = """
            #!/usr/bin/env bash
            set -uo pipefail
            cd "$SANDBOX_IN" || exit 70
            export HOME="$SANDBOX_TMP" TMPDIR="$SANDBOX_TMP"
            timeout --kill-after=1s %ds java -Xms16m -Xmx256m -XX:+ExitOnOutOfMemoryError \
              -Duser.timezone=UTC -Dfile.encoding=UTF-8 -Djava.io.tmpdir="$SANDBOX_TMP" \
              -Duser.home="$SANDBOX_TMP" -cp '/libs/*' ar.edu.utn.frc.tup.p4.sql.run.SqlRunnerMain
            rc=$?
            [ "$rc" -eq 124 ] && exit 45
            [ "$rc" -eq 137 ] && exit 43
            [ "$rc" -eq 3 ] && exit 43
            [ "$rc" -eq 152 ] && exit 44
            [ "$rc" -eq 0 ] && [ -s "$SANDBOX_REPORTS/sql-result.json" ] || exit 70
            printf '0\\n' > "$SANDBOX_STATUS/tool-exit-code"
            exit 0
            """;
    /** Supervisor exit: memory. */
    private static final int EXIT_MEMORY = 43;
    /** Supervisor exit: CPU. */
    private static final int EXIT_CPU = 44;
    /** Supervisor exit: wall time. */
    private static final int EXIT_WALL_TIME = 45;
    /** Container lifecycle port. */
    private final ContainerRunner runner;

    /** Creates the execution adapter.
     * @param container supervised lifecycle implementation
     */
    public SqlContainerExecutor(ContainerRunner container) {
        runner = container;
    }

    /** Executes immutable SQL inside an isolated image.
     * @param input SQL operation
     * @param image immutable deployment image
     * @return complete correlated report
     * @throws RunException for infrastructure, corrupt evidence or incomplete work (a student's own memory, CPU or
     *     time kill is a LIMIT_EXCEEDED report instead)
     */
    public SqlOperationResult execute(SqlOperationInput input, String image) throws RunException {
        return execute(input, image, input.operationId());
    }

    /** Executes one fenced generation, allowing cancellation without touching a later retry.
     * @param input immutable SQL operation
     * @param image pinned SQL image
     * @param generation worker lease identity
     * @return complete correlated report
     * @throws RunException for incomplete or corrupt execution
     */
    public SqlOperationResult execute(SqlOperationInput input, String image, UUID generation) throws RunException {
        byte[] json = SqlJson.MAPPER.writeValueAsBytes(input);
        if (json.length > SqlJson.MAX_INPUT_BYTES) {
            throw new RunException("SQL material exceeds the protocol limit");
        }
        byte[] bundle = BundleTar.write(Map.of("sql-request.json", json));
        String nonce = SupervisedStdin.newNonce();
        int seconds = (int) ((input.limits().workTimeoutMs() + MILLIS_PER_SECOND - 1) / MILLIS_PER_SECOND) + LIFECYCLE_SECONDS;
        RunnerRun run = runner.runSupervised(new SupervisedJob(image, new RunnerLimits(1, MEMORY_MB, PIDS, seconds),
                "sql-" + generation), SupervisedStdin.encode(nonce,
                        SCRIPT.formatted(seconds).getBytes(StandardCharsets.UTF_8), bundle));
        if (studentExceededItsBudget(input, run.outcome())) {
            return limitReport(input);
        }
        if (!(run.outcome() instanceof RunnerOutcome.Exited exited) || exited.exitCode() != 0) {
            throw new RunException("SQL container did not finish successfully: " + describe(run.outcome()));
        }
        SupervisedReport report = SupervisedReport.parse(run.evidence().stdout(), nonce, "sql-result.json");
        if (!"FINISHED".equals(report.result()) || report.junitXml().isEmpty()
                || report.junitXml().orElseThrow().length > SqlJson.MAX_REPORT_BYTES) {
            throw new RunException("SQL supervisor did not supply a complete report: " + verdict(report.result()));
        }
        try {
            SqlOperationResult result = SqlJson.MAPPER.readValue(report.junitXml().orElseThrow(), SqlOperationResult.class);
            SqlReportGuard.requireValid(input, result);
            return result;
        } catch (JacksonException | IllegalArgumentException invalid) {
            throw refused(invalid);
        }
    }

    // Memory (43), CPU (44) and wall-time (45) kills of a student's own work are the student's failure, graded as
    // LIMIT_EXCEEDED; the same kill of a teacher CERTIFY run (or any other exit) stays infrastructure.
    private static boolean studentExceededItsBudget(SqlOperationInput input, RunnerOutcome outcome) {
        if (input.operation() == SqlOperation.CERTIFY) {
            return false;
        }
        return outcome instanceof RunnerOutcome.OomKilled || outcome instanceof RunnerOutcome.Exited exited
                && (exited.exitCode() == EXIT_MEMORY || exited.exitCode() == EXIT_CPU || exited.exitCode() == EXIT_WALL_TIME);
    }

    private static SqlOperationResult limitReport(SqlOperationInput input) {
        return new SqlOperationResult(SqlOperationInput.VERSION, input.operationId(), input.engineVersion(),
                input.exerciseSnapshot(), input.responseSnapshot(), SqlOperationResult.Status.LIMIT_EXCEEDED,
                SqlJson.MAPPER.valueToTree(Map.of("message", "The query exceeded its memory, CPU or time budget")));
    }

    // A decoding error can quote the report, and the report can carry visible rows: keep the class only, as
    // SupervisedReport does for the envelope.
    private static RunException refused(RuntimeException invalid) {
        return new RunException("SQL report is not a complete correlated result (" + invalid.getClass().getSimpleName() + ")");
    }

    // The supervisor's verdict is a short upper-case word; anything else is not repeated into messages or logs.
    private static String verdict(String result) {
        return result != null && result.matches("[A-Z_]{1,32}") ? result : "unrecognized";
    }

    // How the container ended, for the failure message: an exit code or the lifecycle's own verdict,
    // never output of the run.
    private static String describe(RunnerOutcome outcome) {
        if (outcome instanceof RunnerOutcome.Exited exited) {
            return "exit " + exited.exitCode();
        }
        return outcome instanceof RunnerOutcome.TimedOut ? "timed out" : "killed out of memory";
    }

    /** Force-stops only the cancelled worker generation, including blocked stdin delivery.
     * @param engine lifecycle client
     * @param generation lease of the cancelled execution
     */
    public static void cancel(DockerEngine engine, UUID generation) {
        for (var container : engine.control().listContainersCmd().withShowAll(true)
                .withLabelFilter(Map.of(RunnerSpec.COMPONENT_LABEL, RunnerSpec.COMPONENT,
                        RunnerSpec.JOB_LABEL, "sql-" + generation)).exec()) {
            try {
                engine.control().removeContainerCmd(container.getId()).withForce(true).withRemoveVolumes(true).exec();
            } catch (com.github.dockerjava.api.exception.NotFoundException alreadyRemoved) {
                continue;
            }
        }
    }
    /** Removes only SQL-labelled containers older than every possible SQL execution lease.
     * Another worker's sweep or RunnerContainer's own cleanup may remove a listed container first;
     * that race is not a cleanup failure and does not stop the sweep.
     * @param engine lifecycle client
     * @param now current time
     * @return removed containers
     */
    public static int cleanOrphans(DockerEngine engine, Instant now) {
        int removed = 0;
        for (var container : engine.control().listContainersCmd().withShowAll(true)
                .withLabelFilter(Map.of(RunnerSpec.COMPONENT_LABEL, RunnerSpec.COMPONENT)).exec()) {
            Map<String, String> labels = container.getLabels();
            String hint = labels == null ? null : labels.get(RunnerSpec.JOB_LABEL);
            if (hint != null && hint.matches("sql-[0-9a-f-]{36}") && container.getCreated() != null
                    && container.getCreated() < now.minusSeconds(ORPHAN_SECONDS).getEpochSecond()) {
                try {
                    engine.control().removeContainerCmd(container.getId()).withForce(true).withRemoveVolumes(true).exec();
                    removed++;
                } catch (com.github.dockerjava.api.exception.NotFoundException alreadyRemoved) {
                    continue;
                }
            }
        }
        return removed;
    }
}
