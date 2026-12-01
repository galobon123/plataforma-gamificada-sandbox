package ar.edu.utn.frc.tup.p4.grading.domain.target;

/**
 * Execution backend kind for a {@link PipelineTarget} (HU-10.1-T2).
 */
public enum PipelineTargetKind {

    /** GitHub Actions workflow dispatch backend. */
    GITHUB_ACTIONS,

    /** Jenkins pipeline build backend. */
    JENKINS
}
