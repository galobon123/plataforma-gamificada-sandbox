package ar.edu.utn.frc.tup.p4.grading.domain;

import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTargetKind;

/**
 * Non-confidential summary of a pipeline execution target for assignment views.
 * @param id target identifier
 * @param name display name of the target
 * @param kind target kind (e.g. {@code GITHUB_ACTIONS} or {@code JENKINS})
 * @param isDefault whether this target is the active default
 * @param active whether this target is active
 */
public record TargetOption(
        long id,
        String name,
        PipelineTargetKind kind,
        boolean isDefault,
        boolean active) {
}
