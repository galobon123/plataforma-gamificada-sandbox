package ar.edu.utn.frc.tup.p4.grading.adapter.controller.target;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/**
 * Wire response for {@code GET /api/sandbox/grading/targets/assignment}
 * (HU-10.3-T2).
 *
 * @param testsRepo repository of the private tests in {@code owner/repo} format
 * @param testsPath relative path to {@code grading.yml} inside the tests repo
 * @param availableTargets selectable targets ordered by ascending {@code id}
 * @param assignedTargetId explicitly assigned target id, or {@code null}
 * @param effectiveTargetId assigned target id if present, otherwise default id
 * @param locked whether real submissions already exist for the challenge tuple
 * @param lockReason reason code when locked, or {@code null} when unlocked
 */
public record TargetAssignmentResponse(
        @JsonProperty("tests_repo") String testsRepo,
        @JsonProperty("tests_path") String testsPath,
        @JsonProperty("available_targets") List<TargetOptionResponse> availableTargets,
        @JsonProperty("assigned_target_id") Long assignedTargetId,
        @JsonProperty("effective_target_id") long effectiveTargetId,
        boolean locked,
        @JsonProperty("lock_reason") String lockReason) {

    /**
     * Defensive copy of {@code availableTargets}.
     */
    public TargetAssignmentResponse {
        availableTargets = availableTargets != null
                ? List.copyOf(availableTargets)
                : List.of();
    }
}
