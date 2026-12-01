package ar.edu.utn.frc.tup.p4.grading.domain;

import ar.edu.utn.frc.tup.p4.grading.domain.profile.ToolSnapshot;
import java.util.Arrays;
import java.util.Map;
import java.util.Objects;

/**
 * What the coordinator stores when a job is dispatched.
 * @param sourceTarball the student source tarball
 * @param testsTarball the private tests tarball
 * @param gradingConfigJson the validated grading.yml, as JSON
 * @param pipelineTargetId the execution destination the job was sent to
 * @param workflowRunId the CI run id; null when the CI reports none
 * @param componentToolSnapshots catalog data frozen per component id, for a component whose own stack runs a
 *                               different profile than the job's; empty for a v1/v2 job or a v3 job with none
 */
@SuppressWarnings({"PMD.UnusedAssignment", "PMD.NullAssignment"})
public record DispatchRecord(byte[] sourceTarball, byte[] testsTarball, String gradingConfigJson,
                             long pipelineTargetId, String workflowRunId,
                             Map<String, ToolSnapshot> componentToolSnapshots) {

    /** Multiplier for combining field hash codes. */
    private static final int HASH_MULTIPLIER = 31;

    /**
     * A dispatch record with no per-component catalog data to freeze (v1/v2, or a v3 job whose components all
     * run under the job's own profile).
     *
     * @param source the student source tarball
     * @param tests the private tests tarball
     * @param configJson the validated grading.yml, as JSON
     * @param targetId the execution destination the job was sent to
     * @param runId the CI run id; null when the CI reports none
     */
    public DispatchRecord(final byte[] source, final byte[] tests, final String configJson,
                          final long targetId, final String runId) {
        this(source, tests, configJson, targetId, runId, Map.of());
    }

    /** Keeps defensive copies of the byte arrays. */
    public DispatchRecord {
        sourceTarball = sourceTarball == null ? null : sourceTarball.clone();
        testsTarball = testsTarball == null ? null : testsTarball.clone();
        componentToolSnapshots = componentToolSnapshots == null ? Map.of() : Map.copyOf(componentToolSnapshots);
    }

    @Override
    public byte[] sourceTarball() {
        return sourceTarball == null ? null : sourceTarball.clone();
    }

    @Override
    public byte[] testsTarball() {
        return testsTarball == null ? null : testsTarball.clone();
    }

    @Override
    public boolean equals(final Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof DispatchRecord other)) {
            return false;
        }
        return pipelineTargetId == other.pipelineTargetId
                && Arrays.equals(sourceTarball, other.sourceTarball)
                && Arrays.equals(testsTarball, other.testsTarball)
                && Objects.equals(gradingConfigJson, other.gradingConfigJson)
                && Objects.equals(workflowRunId, other.workflowRunId)
                && Objects.equals(componentToolSnapshots, other.componentToolSnapshots);
    }

    @Override
    public int hashCode() {
        int result = Objects.hash(gradingConfigJson, pipelineTargetId, workflowRunId, componentToolSnapshots);
        result = HASH_MULTIPLIER * result + Arrays.hashCode(sourceTarball);
        result = HASH_MULTIPLIER * result + Arrays.hashCode(testsTarball);
        return result;
    }
}
