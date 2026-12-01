package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Dry-run request (HU-9.2-T2): a draft grading.yml tried on the model solution.
 * Not a submission: no student, course, attempt or profile.
 *
 * @param gradingConfig draft grading.yml content
 * @param source repo and sha of the model solution
 * @param tests repo, sha and path of the private tests
 */
public record DryRunRequest(
        @NotBlank @Size(max = DryRunRequest.MAX_CONFIG_CHARS) @JsonProperty("grading_config") String gradingConfig,
        @NotNull @Valid CreateExecutionRequest.SourceRequest source,
        @NotNull @Valid CreateExecutionRequest.TestsRequest tests) {

    /**
     * Cap in characters, not bytes. The 256 KiB UTF-8 cap
     * ({@code PendingJobStep.MAX_GRADING_YML_BYTES}) is
     * enforced by the service (HU-9.2-T3).
     */
    public static final int MAX_CONFIG_CHARS = 256 * 1024;
}
