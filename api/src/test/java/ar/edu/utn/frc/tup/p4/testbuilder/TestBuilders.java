package ar.edu.utn.frc.tup.p4.testbuilder;

/**
 * Static factory providing clean and discoverable entrypoints to all test data builders.
 */
public final class TestBuilders {

    private TestBuilders() {
    }

    /**
     * @return builder for a {@link ar.edu.utn.frc.tup.p4.grading.domain.GradingJob} in PENDING state
     */
    public static GradingJobTestBuilder aGradingJob() {
        return GradingJobTestBuilder.aGradingJob();
    }

    /**
     * @return builder for a {@link ar.edu.utn.frc.tup.p4.grading.domain.GradingJob} in DISPATCHED state
     */
    public static GradingJobTestBuilder aDispatchedJob() {
        return GradingJobTestBuilder.aDispatchedJob();
    }

    /**
     * @return builder for a {@link ar.edu.utn.frc.tup.p4.grading.domain.GradingJob} in RUNNING state
     */
    public static GradingJobTestBuilder aRunningJob() {
        return GradingJobTestBuilder.aRunningJob();
    }

    /**
     * @return builder for a {@link ar.edu.utn.frc.tup.p4.grading.domain.GradingJob} in COMPLETED state
     */
    public static GradingJobTestBuilder aCompletedJob() {
        return GradingJobTestBuilder.aCompletedJob();
    }

    /**
     * @return builder for a {@link ar.edu.utn.frc.tup.p4.grading.domain.GradingJob} in TIMED_OUT state
     */
    public static GradingJobTestBuilder aTimedOutJob() {
        return GradingJobTestBuilder.aTimedOutJob();
    }

    /**
     * @return builder for a {@link ar.edu.utn.frc.tup.p4.grading.adapter.persistence.GradingJobEntity}
     */
    public static GradingJobEntityTestBuilder aGradingJobEntity() {

        return GradingJobEntityTestBuilder.aGradingJobEntity();
    }

    /**
     * @return builder for an {@link ar.edu.utn.frc.tup.p4.executions.domain.Execution}
     */
    public static ExecutionTestBuilder anExecution() {
        return ExecutionTestBuilder.anExecution();
    }

    /**
     * @return builder for an {@link ar.edu.utn.frc.tup.p4.executions.adapter.persistence.ExecutionEntity}
     */
    public static ExecutionEntityTestBuilder anExecutionEntity() {
        return ExecutionEntityTestBuilder.anExecutionEntity();
    }

    /**
     * @return builder for {@link ar.edu.utn.frc.tup.p4.executions.domain.GradingInputs}
     */
    public static GradingInputsTestBuilder aGradingInputs() {
        return GradingInputsTestBuilder.aGradingInputs();
    }

    /**
     * @return builder for {@link ar.edu.utn.frc.tup.p4.grading.domain.JobClaim}
     */
    public static JobClaimTestBuilder aJobClaim() {
        return JobClaimTestBuilder.aJobClaim();
    }

    /**
     * @return builder for {@link ar.edu.utn.frc.tup.p4.grading.domain.manifest.GradingManifest}
     */
    public static GradingManifestTestBuilder aGradingManifest() {
        return GradingManifestTestBuilder.aGradingManifest();
    }

    /**
     * @return builder for {@link ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestLimits}
     */
    public static ManifestLimitsTestBuilder aManifestLimits() {
        return ManifestLimitsTestBuilder.aManifestLimits();
    }

    /**
     * @return builder for {@link ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestSuite}
     */
    public static ManifestSuiteTestBuilder aManifestSuite() {
        return ManifestSuiteTestBuilder.aManifestSuite();
    }

    /**
     * @return builder for {@link ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestMaterial}
     */
    public static ManifestMaterialTestBuilder aManifestMaterial() {
        return ManifestMaterialTestBuilder.aManifestMaterial();
    }

    /**
     * @return builder for {@link ar.edu.utn.frc.tup.p4.grading.domain.manifest.RunnerSpec}
     */
    public static RunnerSpecTestBuilder aRunnerSpec() {
        return RunnerSpecTestBuilder.aRunnerSpec();
    }

    /**
     * @return builder for {@link ar.edu.utn.frc.tup.p4.grading.domain.ResultEnvelope}
     */
    public static ResultEnvelopeTestBuilder aResultEnvelope() {
        return ResultEnvelopeTestBuilder.aResultEnvelope();
    }

    /**
     * @return builder for {@link ar.edu.utn.frc.tup.p4.security.agent.oidc.OidcToken}
     */
    public static OidcTokenTestBuilder anOidcToken() {
        return OidcTokenTestBuilder.anOidcToken();
    }

    /**
     * @return builder for {@link ar.edu.utn.frc.tup.p4.executions.adapter.controller.CreateExecutionRequest}
     */
    public static CreateExecutionRequestTestBuilder aCreateExecutionRequest() {
        return CreateExecutionRequestTestBuilder.aCreateExecutionRequest();
    }

    /**
     * @return builder for {@link ar.edu.utn.frc.tup.p4.executions.adapter.persistence.OutboxMessageEntity}
     */
    public static OutboxMessageEntityTestBuilder anOutboxMessageEntity() {
        return OutboxMessageEntityTestBuilder.anOutboxMessageEntity();
    }


    /**
     * @return builder for execution responses
     */
    public static ExecutionResponseTestBuilder anExecutionResponse() {
        return ExecutionResponseTestBuilder.anExecutionResponse();
    }
}

