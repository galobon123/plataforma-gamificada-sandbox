package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * @param score total score, only when the job is COMPLETED and was scored
 * @param compilation OK or FAILED, only with the public status COMPLETED
 * @param suites each suite with its score, only with COMPLETED
 * @param tests each test, only with COMPLETED; never a message or a trace
 */
// HU-9.2-T6: the grade of a dry-run, unwrapped into DryRunResponse.
@JsonInclude(JsonInclude.Include.NON_NULL)
public record DryRunGradeResponse(ScoreResponse score, CompilationResponse compilation,
                                  List<DryRunSuiteResponse> suites, List<TestResponse> tests) {
}
