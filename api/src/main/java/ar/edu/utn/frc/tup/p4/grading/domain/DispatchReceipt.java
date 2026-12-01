package ar.edu.utn.frc.tup.p4.grading.domain;

/**
 * Acknowledgement of a dispatch.
 *
 * @param workflowRunId the CI run id; null when the CI does not report one
 */
public record DispatchReceipt(String workflowRunId) {
}
