package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * @param id id of the suite in the draft
 * @param status COMPLETED, TIMEOUT, OOM or ERROR, as the agent reported it
 * @param score recomputed score of the suite, null if it was not recomputed
 * @param passedTests tests that passed, null if not recomputed
 * @param totalTests tests that were scored, null if not recomputed
 */
// HU-9.2-T6: one suite of a dry-run, its status joined with its score.
@JsonInclude(JsonInclude.Include.NON_NULL)
public record DryRunSuiteResponse(String id, String status, ScoreResponse score,
                                  @JsonProperty("passed_tests") Integer passedTests,
                                  @JsonProperty("total_tests") Integer totalTests) {
}
