package ar.edu.utn.frc.tup.p4.agent.result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Fuses one {@link AgentResult} per selected component into schema_version 3 (PR-7b).
 */
class PerComponentResultsTest {

    private static final Evidence EMPTY_EVIDENCE = new Evidence("", "", false);
    private static final Evidence JOB_EVIDENCE = new Evidence("job stdout", "job stderr", false);

    private static AgentResult okResult(String suiteId, String testName) {
        NormalizedSuite suite = new NormalizedSuite(suiteId, SuiteState.COMPLETED, List.of());
        NormalizedTest test = new NormalizedTest(suiteId, new TestRef("pkg.TestClass", testName), List.of(),
                TestStatus.PASSED);
        NormalizedResult normalized = new NormalizedResult(new Compilation(CompilationState.OK),
                List.of(suite), List.of(test));
        return AgentResult.completed(normalized, EMPTY_EVIDENCE);
    }

    private static AgentResult failedCompilationResult(String reason) {
        NormalizedResult normalized = new NormalizedResult(new Compilation(CompilationState.FAILED, reason),
                List.of(), List.of());
        return AgentResult.completed(normalized, EMPTY_EVIDENCE);
    }

    @Test
    void twoCompletedComponentsBothCompilingOkProduceMergedVersion3Result() {
        ComponentRun api = new ComponentRun("api", okResult("suite-api", "testApi"));
        ComponentRun web = new ComponentRun("web", okResult("suite-web", "testWeb"));

        AgentResult merged = PerComponentResults.merge(List.of(api, web), JOB_EVIDENCE);

        assertThat(merged.schemaVersion()).isEqualTo(3);
        assertThat(merged.status()).isEqualTo(JobStatus.COMPLETED);
        assertThat(merged.cause()).isNull();
        assertThat(merged.evidence()).isSameAs(JOB_EVIDENCE);

        NormalizedResult scoring = merged.scoring();
        assertThat(scoring).isNotNull();
        assertThat(scoring.compilation().status()).isEqualTo(CompilationState.OK);
        assertThat(scoring.compilation().reason()).isNull();

        assertThat(scoring.components()).containsExactly(
                new ComponentOutcome("api", JobStatus.COMPLETED, new Compilation(CompilationState.OK)),
                new ComponentOutcome("web", JobStatus.COMPLETED, new Compilation(CompilationState.OK))
        );

        assertThat(scoring.suites()).extracting(NormalizedSuite::id)
                .containsExactly("suite-api", "suite-web");
        assertThat(scoring.tests()).extracting(test -> test.test().methodName())
                .containsExactly("testApi", "testWeb");
    }

    @Test
    void twoCompletedComponentsOneCompilingOkAndOneFailedKeepRootOkAndIsolateFailure() {
        ComponentRun api = new ComponentRun("api", okResult("suite-api", "testApi"));
        ComponentRun web = new ComponentRun("web", failedCompilationResult("syntax error"));

        AgentResult merged = PerComponentResults.merge(List.of(api, web), JOB_EVIDENCE);

        assertThat(merged.schemaVersion()).isEqualTo(3);
        assertThat(merged.status()).isEqualTo(JobStatus.COMPLETED);

        NormalizedResult scoring = merged.scoring();
        assertThat(scoring.compilation().status()).isEqualTo(CompilationState.OK);
        assertThat(scoring.compilation().reason()).isNull();

        assertThat(scoring.components()).containsExactly(
                new ComponentOutcome("api", JobStatus.COMPLETED, new Compilation(CompilationState.OK)),
                new ComponentOutcome("web", JobStatus.COMPLETED,
                        new Compilation(CompilationState.FAILED, "syntax error"))
        );

        assertThat(scoring.suites()).extracting(NormalizedSuite::id)
                .containsExactly("suite-api");
        assertThat(scoring.tests()).extracting(test -> test.test().methodName())
                .containsExactly("testApi");
    }

    @Test
    void twoCompletedComponentsBothFailingCompilationYieldFailedRootWithContractReason() {
        ComponentRun api = new ComponentRun("api", failedCompilationResult("compile err 1"));
        ComponentRun web = new ComponentRun("web", failedCompilationResult("compile err 2"));

        AgentResult merged = PerComponentResults.merge(List.of(api, web), JOB_EVIDENCE);

        assertThat(merged.schemaVersion()).isEqualTo(3);
        assertThat(merged.status()).isEqualTo(JobStatus.COMPLETED);

        NormalizedResult scoring = merged.scoring();
        assertThat(scoring.compilation().status()).isEqualTo(CompilationState.FAILED);
        assertThat(scoring.compilation().reason()).isEqualTo("no selected component compiled");

        assertThat(scoring.components()).containsExactly(
                new ComponentOutcome("api", JobStatus.COMPLETED,
                        new Compilation(CompilationState.FAILED, "compile err 1")),
                new ComponentOutcome("web", JobStatus.COMPLETED,
                        new Compilation(CompilationState.FAILED, "compile err 2"))
        );
        assertThat(scoring.suites()).isEmpty();
        assertThat(scoring.tests()).isEmpty();
    }

    @Test
    void completedAndTimeoutComponentsKeepWholeJobCompletedAndRecordTimeoutOutcome() {
        ComponentRun api = new ComponentRun("api", okResult("suite-api", "testApi"));
        ComponentRun web = new ComponentRun("web", AgentResult.timeout(EMPTY_EVIDENCE));

        AgentResult merged = PerComponentResults.merge(List.of(api, web), JOB_EVIDENCE);

        assertThat(merged.schemaVersion()).isEqualTo(3);
        assertThat(merged.status()).isEqualTo(JobStatus.COMPLETED);

        NormalizedResult scoring = merged.scoring();
        assertThat(scoring.compilation().status()).isEqualTo(CompilationState.OK);

        assertThat(scoring.components()).containsExactly(
                new ComponentOutcome("api", JobStatus.COMPLETED, new Compilation(CompilationState.OK)),
                new ComponentOutcome("web", JobStatus.TIMEOUT,
                        new Compilation(CompilationState.FAILED, "TIMEOUT"))
        );
        assertThat(scoring.suites()).extracting(NormalizedSuite::id).containsExactly("suite-api");
        assertThat(scoring.tests()).extracting(test -> test.test().methodName()).containsExactly("testApi");
    }

    @Test
    void completedAndOomComponentsKeepWholeJobCompletedAndRecordOomOutcome() {
        ComponentRun api = new ComponentRun("api", okResult("suite-api", "testApi"));
        ComponentRun web = new ComponentRun("web", AgentResult.oom(EMPTY_EVIDENCE));

        AgentResult merged = PerComponentResults.merge(List.of(api, web), JOB_EVIDENCE);

        assertThat(merged.schemaVersion()).isEqualTo(3);
        assertThat(merged.status()).isEqualTo(JobStatus.COMPLETED);

        NormalizedResult scoring = merged.scoring();
        assertThat(scoring.compilation().status()).isEqualTo(CompilationState.OK);

        assertThat(scoring.components()).containsExactly(
                new ComponentOutcome("api", JobStatus.COMPLETED, new Compilation(CompilationState.OK)),
                new ComponentOutcome("web", JobStatus.OOM,
                        new Compilation(CompilationState.FAILED, "OOM"))
        );
        assertThat(scoring.suites()).extracting(NormalizedSuite::id).containsExactly("suite-api");
        assertThat(scoring.tests()).extracting(test -> test.test().methodName()).containsExactly("testApi");
    }

    @Test
    void infraErrorOnAnyComponentShortCircuitsToJobInfraErrorUsingFirstInfraErrorCause() {
        Cause firstCause = Cause.of(CauseCode.RUNNER_FAILED, "container died");
        Cause secondCause = Cause.of(CauseCode.RUN_FOLDER_UNAVAILABLE, "disk unreadable");

        ComponentRun api = new ComponentRun("api", okResult("suite-api", "testApi"));
        ComponentRun worker = new ComponentRun("worker", AgentResult.infraError(firstCause, EMPTY_EVIDENCE));
        ComponentRun db = new ComponentRun("db", AgentResult.infraError(secondCause, EMPTY_EVIDENCE));

        AgentResult merged = PerComponentResults.merge(List.of(api, worker, db), JOB_EVIDENCE);

        assertThat(merged.status()).isEqualTo(JobStatus.INFRA_ERROR);
        assertThat(merged.cause()).isEqualTo(firstCause);
        assertThat(merged.schemaVersion()).isNull();
        assertThat(merged.scoring()).isNull();
        assertThat(merged.evidence()).isSameAs(JOB_EVIDENCE);
    }

    @Test
    void emptyRunsListThrowsIllegalArgumentException() {
        List<ComponentRun> empty = List.of();
        assertThatThrownBy(() -> PerComponentResults.merge(empty, JOB_EVIDENCE))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("runs must not be empty");
    }

    @Test
    void passedEvidenceIsPreservedInBothCompletedAndInfraErrorBranches() {
        Evidence customEvidence = new Evidence("custom stdout", "custom stderr", true);

        ComponentRun okRun = new ComponentRun("api", okResult("suite-api", "testApi"));
        AgentResult completedMerged = PerComponentResults.merge(List.of(okRun), customEvidence);
        assertThat(completedMerged.evidence()).isSameAs(customEvidence);

        Cause cause = Cause.of(CauseCode.INTERNAL_ERROR, "failed");
        ComponentRun errorRun = new ComponentRun("api", AgentResult.infraError(cause, EMPTY_EVIDENCE));
        AgentResult errorMerged = PerComponentResults.merge(List.of(errorRun), customEvidence);
        assertThat(errorMerged.evidence()).isSameAs(customEvidence);
    }
}
