package ar.edu.utn.frc.tup.p4.grading.adapter.controller.target;

import ar.edu.utn.frc.tup.p4.shared.TestsScope;
import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import tools.jackson.databind.annotation.JsonDeserialize;

/**
 * Wire request for {@code PUT /api/sandbox/grading/targets/assignment} (HU-10.3-T3).
 *
 * @param testsRepo tests repository in {@code owner/repo} format
 * @param testsPath relative path to {@code grading.yml} in tests repository
 * @param targetId pipeline target to assign, or {@code null} to remove; must be a whole number
 *                 (a decimal such as {@code 2.9} is rejected with 400)
 */
public record TargetAssignmentRequest(
        @NotBlank
        @Size(max = TestsScope.REPO_MAX_LENGTH)
        @Pattern(regexp = TestsScope.REPO_PATTERN)
        @JsonProperty("tests_repo")
        String testsRepo,

        @NotBlank
        @Size(max = TestsScope.TESTS_PATH_MAX_LENGTH)
        @Pattern(regexp = TestsScope.TESTS_PATH_PATTERN)
        @JsonProperty("tests_path")
        String testsPath,

        @JsonAlias("pipeline_target_id")
        @JsonDeserialize(using = WholeNumberLongDeserializer.class)
        @JsonProperty("target_id")
        Long targetId) {
}
