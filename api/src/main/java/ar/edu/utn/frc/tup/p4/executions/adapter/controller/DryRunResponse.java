package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import ar.edu.utn.frc.tup.p4.executions.domain.DryRunOutcome;
import ar.edu.utn.frc.tup.p4.executions.domain.DryRunSuiteScore;
import ar.edu.utn.frc.tup.p4.executions.domain.DryRunView;
import ar.edu.utn.frc.tup.p4.executions.domain.ExecutionStatus;
import ar.edu.utn.frc.tup.p4.executions.domain.GradingJobState;
import ar.edu.utn.frc.tup.p4.executions.domain.PublicExecutionStatus;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * @param dryRunId id of the dry-run
 * @param status public status, the same translation as GET /executions/{id}
 * @param configSha256 hex SHA-256 of the draft
 * @param createdAt UTC instant in seconds the dry-run was accepted
 * @param completedAt UTC instant in seconds it ended, null while in flight
 * @param failure technical failure information when status is INTERNAL_ERROR (HU-12.1-T2)
 * @param grade score and detail, null when there is neither
 */
// HU-9.2-T6: body of GET /executions/dry-run/{dryRunId}.
@JsonInclude(JsonInclude.Include.NON_NULL)
public record DryRunResponse(@JsonProperty("dry_run_id") String dryRunId, String status,
                             @JsonProperty("config_sha256") String configSha256,
                             @JsonProperty("created_at") String createdAt,
                             @JsonProperty("completed_at") String completedAt,
                             @JsonProperty("failure") FailureResponse failure,
                             @JsonUnwrapped DryRunGradeResponse grade) {

    /**
     * Preserves the 6-parameter constructor before failure was added.
     * @param id id of the dry-run
     * @param currentStatus public execution status
     * @param hash hex SHA-256 of the draft
     * @param created instant the dry-run was accepted
     * @param completed instant it ended
     * @param gradeResponse grade information
     */
    public DryRunResponse(final String id, final String currentStatus, final String hash,
                          final String created, final String completed, final DryRunGradeResponse gradeResponse) {
        this(id, currentStatus, hash, created, completed, null, gradeResponse);
    }

    /**
     * The score shows once the job is COMPLETED; the detail only with the
     * public status COMPLETED, as in {@link ExecutionResponse}.
     * @param view the dry-run read from the registry
     * @return its body
     */
    public static DryRunResponse from(final DryRunView view) {
        final GradingJobState state = GradingJobState.valueOf(view.state());
        final DryRunOutcome outcome = view.outcome();
        final AgentResultJson report = AgentResultJson.parse(outcome.result());
        final ExecutionStatus status = PublicExecutionStatus.of(state, report.status());
        final ScoreResponse score = state == GradingJobState.COMPLETED
                ? ScoreResponse.of(outcome.scoreEarned(), outcome.scoreMax()) : null;
        final boolean graded = status == ExecutionStatus.COMPLETED;
        final FailureResponse failure = status == ExecutionStatus.INTERNAL_ERROR
                ? FailureResponse.of(outcome.result(), view.failureCause()) : null;
        final DryRunGradeResponse grade = graded
                ? new DryRunGradeResponse(score, report.compilation(),
                        suites(report.suites(), outcome.suiteScores()), report.tests())
                : gradeOf(score);
        return new DryRunResponse(view.dryRunId().toString(), status.name(), view.configSha256(),
                seconds(view.createdAt()), seconds(view.completedAt()), failure, grade);
    }

    private static DryRunGradeResponse gradeOf(final ScoreResponse score) {
        return score == null ? null : new DryRunGradeResponse(score, null, null, null);
    }

    private static List<DryRunSuiteResponse> suites(final List<SuiteResponse> reported,
                                                    final List<DryRunSuiteScore> scores) {
        final Map<String, DryRunSuiteScore> scoreById = new HashMap<>();
        for (final DryRunSuiteScore score : scores) {
            scoreById.putIfAbsent(score.suiteId(), score);
        }
        final List<DryRunSuiteResponse> suites = new ArrayList<>();
        for (final SuiteResponse suite : reported) {
            final DryRunSuiteScore score = scoreById.get(suite.id());
            suites.add(score == null
                    ? new DryRunSuiteResponse(suite.id(), suite.status(), null, null, null)
                    : new DryRunSuiteResponse(suite.id(), suite.status(),
                            ScoreResponse.of(score.earned(), score.max()), score.passedTests(),
                            score.totalTests()));
        }
        return suites;
    }

    private static String seconds(final Instant instant) {
        return instant == null ? null : instant.truncatedTo(ChronoUnit.SECONDS).toString();
    }
}
