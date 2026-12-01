package ar.edu.utn.frc.tup.p4.grading.adapter.controller.target;

import java.util.List;

/**
 * Envelope response listing registered execution targets (HU-10.1-T2).
 *
 * @param items targets ordered by id ascending
 */
public record PipelineTargetListResponse(
        List<PipelineTargetResponse> items
) {
}
