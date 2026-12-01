package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.executions.domain.GradingJobState;
import ar.edu.utn.frc.tup.p4.executions.domain.GradingJobSummary;
import ar.edu.utn.frc.tup.p4.executions.domain.GradingJobPage;
import ar.edu.utn.frc.tup.p4.executions.domain.GradingJobView;
import ar.edu.utn.frc.tup.p4.executions.domain.SuiteScore;
import ar.edu.utn.frc.tup.p4.executions.domain.port.GradingJobLookup;
import ar.edu.utn.frc.tup.p4.grading.adapter.AgentResultStatus;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingConfigParser;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingParseException;
import ar.edu.utn.frc.tup.p4.grading.adapter.AgentResultReader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Query adapter over the Spring Data jobs repository.
 * Recomputes the scores and counts per suite (HU-8.4-T7).
 */
@Component
public final class GradingJobLookupAdapter implements GradingJobLookup {

    /** Logs the stored configs that no longer parse. */
    private static final Logger LOG = LoggerFactory.getLogger(GradingJobLookupAdapter.class);

    /** Terminal state that admits score computation. */
    private static final String COMPLETED = GradingJobState.COMPLETED.name();

    /** Spring Data jobs repository. */
    private final GradingJobRepository repository;

    /** Reader of the stored grading_config. */
    private final GradingConfigParser parser;

    /**
     * @param gradingJobRepository Spring Data jobs repository
     * @param configParser reader of the stored grading_config
     */
    public GradingJobLookupAdapter(final GradingJobRepository gradingJobRepository,
                                   final GradingConfigParser configParser) {
        this.repository = Objects.requireNonNull(gradingJobRepository, "gradingJobRepository");
        this.parser = Objects.requireNonNull(configParser, "configParser");
    }

    @Override
    public Optional<GradingJobView> findByExecutionId(final UUID executionId, final UUID organizationId) {
        return repository.findByExecutionIdAndOrganizationId(executionId, organizationId)
                .map(this::withSuiteScores);
    }

    @Override
    public GradingJobPage findByAttemptId(final String attemptId, final int page, final int size,
                                          final UUID organizationId) {
        final List<GradingJobSummary> items = repository.findSummariesByOrganizationAndAttemptId(
                        organizationId, attemptId, size, (long) page * size)
                .stream().map(GradingJobLookupAdapter::summaryOf).toList();
        return new GradingJobPage(items, repository.countNormalJobsByOrganizationAndAttemptId(organizationId, attemptId));
    }

    private static GradingJobSummary summaryOf(final GradingJobSummaryRow row) {
        return new GradingJobSummary(row.getExecutionId(), row.getState(), row.getAgentStatus(),
                row.getScoreEarned(), row.getScoreMax(), row.getCreatedAt(), row.getCompletedAt(),
                row.getSourceSha(), row.getProfileId());
    }

    private GradingJobView withSuiteScores(final GradingJobView view) {
        return view.withSuiteScores(suiteScoresOf(view));
    }

    private List<SuiteScore> suiteScoresOf(final GradingJobView view) {
        if (!COMPLETED.equals(view.state()) || view.gradingConfig() == null
                || !AgentResultStatus.isScored(view.result())) {
            return List.of();
        }
        try {
            return AgentResultReader.score(
                    parser.parseStored(view.gradingConfig()), view.result())
                    .suites().stream()
                    .map(s -> new SuiteScore(s.suiteId(), s.earned(), s.max(), s.passedTests(),
                            s.totalTests()))
                    .toList();
        } catch (GradingParseException ex) {
            // A config that no longer parses still lets the teacher see the run.
            // Logs the exception message only: the stored config can be large.
            LOG.warn("Stored grading config no longer parses for execution {}: {}",
                    view.executionId(), ex.getMessage());
            return List.of();
        }
    }
}
