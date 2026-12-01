package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.executions.domain.GradingJobView;
import ar.edu.utn.frc.tup.p4.executions.domain.SuiteScore;
import ar.edu.utn.frc.tup.p4.grading.GradingProfileFixtures;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingConfigParser;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class GradingJobLookupAdapterTest {

    private static final UUID ORGANIZATION_ID = UUID.fromString("22222222-2222-4222-8222-222222222222");

    private static final String DIGEST = "ghcr.io/x/y@sha256:" + "c".repeat(64);

    private static final String CONFIG = "{\"schemaVersion\":1,\"profile\":\"java21-junit\",\"suites\":["
            + "{\"id\":\"base-tests\",\"name\":\"base-tests\",\"points\":60,"
            + "\"select\":{\"classes\":[\"ar.edu.utn.BasicTest\"]},\"scoring\":\"proportional\"},"
            + "{\"id\":\"edge-tests\",\"name\":\"edge-tests\",\"points\":40,"
            + "\"select\":{\"classes\":[\"ar.edu.utn.EdgeTest\"]},\"scoring\":\"all_or_nothing\"}]}";

    private static final String RESULT = "{\"status\":\"COMPLETED\",\"compilation\":{\"status\":\"OK\"},\"suites\":["
            + "{\"id\":\"base-tests\",\"status\":\"COMPLETED\",\"discovered\":[{\"class_name\":\"ar.edu.utn.BasicTest\",\"method_name\":\"m1\"}]},"
            + "{\"id\":\"edge-tests\",\"status\":\"COMPLETED\",\"discovered\":[{\"class_name\":\"ar.edu.utn.EdgeTest\",\"method_name\":\"m2\"}]}],"
            + "\"tests\":["
            + "{\"suite\":\"base-tests\",\"class_name\":\"ar.edu.utn.BasicTest\",\"method_name\":\"m1\",\"tags\":[],\"status\":\"PASSED\"},"
            + "{\"suite\":\"edge-tests\",\"class_name\":\"ar.edu.utn.EdgeTest\",\"method_name\":\"m2\",\"tags\":[],\"status\":\"FAILED\"}]}";

    @Mock
    private GradingJobRepository repository;

    private GradingConfigParser parser;
    private GradingJobLookupAdapter lookupAdapter;

    @BeforeEach
    void setUp() {
        this.parser = GradingProfileFixtures.parser();
        this.lookupAdapter = new GradingJobLookupAdapter(repository, parser);
    }

    @Test
    void returnsTheViewOfTheJobLinkedToTheExecution() {
        final UUID executionId = UUID.randomUUID();
        final GradingJobView view = new GradingJobView(executionId, "PENDING", null, null, null);
        when(repository.findByExecutionIdAndOrganizationId(executionId, ORGANIZATION_ID)).thenReturn(Optional.of(view));

        assertThat(lookupAdapter.findByExecutionId(executionId, ORGANIZATION_ID)).contains(view);
    }

    @Test
    void returnsEmptyWhenTheExecutionHasNoJob() {
        final UUID executionId = UUID.randomUUID();
        when(repository.findByExecutionIdAndOrganizationId(executionId, ORGANIZATION_ID)).thenReturn(Optional.empty());

        assertThat(lookupAdapter.findByExecutionId(executionId, ORGANIZATION_ID)).isEmpty();
    }

    @Test
    void returnsTheViewWithGradingConfigWhenPresent() {
        final UUID executionId = UUID.randomUUID();
        final String config = "{\"suites\":[{\"id\":\"s1\",\"visibility\":\"score\"}]}";
        final GradingJobView view = new GradingJobView(executionId, "COMPLETED", null, null, null, config);
        when(repository.findByExecutionIdAndOrganizationId(executionId, ORGANIZATION_ID)).thenReturn(Optional.of(view));

        final Optional<GradingJobView> result = lookupAdapter.findByExecutionId(executionId, ORGANIZATION_ID);
        assertThat(result).contains(view);
        assertThat(result.orElseThrow().gradingConfig()).isEqualTo(config);
    }

    @Test
    void logsAWarningAndKeepsServingWhenTheStoredConfigNoLongerParses() {
        final UUID executionId = UUID.randomUUID();
        final GradingJobView view = new GradingJobView(executionId, "COMPLETED", RESULT,
                new BigDecimal("60.00"), new BigDecimal("100.00"), "{\"suites\":[]}");
        when(repository.findByExecutionIdAndOrganizationId(executionId, ORGANIZATION_ID)).thenReturn(Optional.of(view));
        final Logger logger = (Logger) LoggerFactory.getLogger(GradingJobLookupAdapter.class);
        final ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            final Optional<GradingJobView> result = lookupAdapter.findByExecutionId(executionId, ORGANIZATION_ID);

            assertThat(result.orElseThrow().suiteScores()).isEmpty();
        } finally {
            logger.detachAppender(appender);
        }

        assertThat(appender.list).singleElement().satisfies(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.WARN);
            assertThat(event.getFormattedMessage()).contains(executionId.toString());
            assertThat(event.getFormattedMessage()).doesNotContain("suites");
        });
    }

    @Test
    void computesSuiteScoresWhenJobCompletedAndResultScored() {
        final UUID executionId = UUID.randomUUID();
        // Issue 388: enrichment must preserve metadata while computing suite scores.
        final Instant created = Instant.parse("2026-10-19T10:00:00Z");
        final GradingJobView view = new GradingJobView(executionId, "COMPLETED", RESULT,
                new BigDecimal("60.00"), new BigDecimal("100.00"), CONFIG, List.of(),
                created, created.plusSeconds(10), created.plusSeconds(12), "attempt-42", "sha", "profile", null, "1.2.2", DIGEST);
        when(repository.findByExecutionIdAndOrganizationId(executionId, ORGANIZATION_ID)).thenReturn(Optional.of(view));

        final Optional<GradingJobView> result = lookupAdapter.findByExecutionId(executionId, ORGANIZATION_ID);

        assertThat(result).isPresent();
        final GradingJobView mapped = result.orElseThrow();
        assertThat(mapped.suiteScores()).isNotNull().hasSize(2);
        assertThat(mapped.createdAt()).isEqualTo(created);
        assertThat(mapped.claimedAt()).isEqualTo(created.plusSeconds(10));
        assertThat(mapped.completedAt()).isEqualTo(created.plusSeconds(12));
        assertThat(mapped.attemptId()).isEqualTo("attempt-42");
        assertThat(mapped.sourceSha()).isEqualTo("sha");
        assertThat(mapped.profileId()).isEqualTo("profile");
        assertThat(mapped.toolVersion()).isEqualTo("1.2.2");
        assertThat(mapped.runnerImageDigest()).isEqualTo(DIGEST);

        final SuiteScore suite1 = mapped.suiteScores().get(0);
        assertThat(suite1.suiteId()).isEqualTo("base-tests");
        assertThat(suite1.earned()).isEqualByComparingTo(new BigDecimal("60.00"));
        assertThat(suite1.max()).isEqualByComparingTo(new BigDecimal("60.00"));
        assertThat(suite1.passedTests()).isEqualTo(1);
        assertThat(suite1.totalTests()).isEqualTo(1);

        final SuiteScore suite2 = mapped.suiteScores().get(1);
        assertThat(suite2.suiteId()).isEqualTo("edge-tests");
        assertThat(suite2.earned()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(suite2.max()).isEqualByComparingTo(new BigDecimal("40.00"));
        assertThat(suite2.passedTests()).isEqualTo(0);
        assertThat(suite2.totalTests()).isEqualTo(1);
    }

    @Test
    void computesSuiteScoresWhenGradingConfigPointsDoNotSumTo100() {
        final UUID executionId = UUID.randomUUID();
        final String config40 = "{\"schemaVersion\":1,\"profile\":\"java21-junit\",\"suites\":["
                + "{\"id\":\"base-tests\",\"name\":\"base-tests\",\"points\":40,"
                + "\"select\":{\"classes\":[\"ar.edu.utn.BasicTest\"]},\"scoring\":\"proportional\"}]}";
        final GradingJobView view = new GradingJobView(executionId, "COMPLETED", RESULT,
                new BigDecimal("40.00"), new BigDecimal("40.00"), config40);
        when(repository.findByExecutionIdAndOrganizationId(executionId, ORGANIZATION_ID)).thenReturn(Optional.of(view));

        final Optional<GradingJobView> result = lookupAdapter.findByExecutionId(executionId, ORGANIZATION_ID);

        assertThat(result).isPresent();
        final GradingJobView mapped = result.orElseThrow();
        assertThat(mapped.suiteScores()).isNotNull().hasSize(1);
        final SuiteScore suite = mapped.suiteScores().get(0);
        assertThat(suite.suiteId()).isEqualTo("base-tests");
        assertThat(suite.earned()).isEqualByComparingTo(new BigDecimal("100.00"));
        assertThat(suite.max()).isEqualByComparingTo(new BigDecimal("100.00"));
    }

    @Test
    void returnsEmptySuiteScoresWhenGradingConfigIsInvalid() {
        final UUID executionId = UUID.randomUUID();
        final String brokenConfig = "invalid yaml content";
        final GradingJobView view = new GradingJobView(executionId, "COMPLETED", RESULT,
                BigDecimal.ZERO, BigDecimal.TEN, brokenConfig);
        when(repository.findByExecutionIdAndOrganizationId(executionId, ORGANIZATION_ID)).thenReturn(Optional.of(view));

        final Optional<GradingJobView> result = lookupAdapter.findByExecutionId(executionId, ORGANIZATION_ID);

        assertThat(result).isPresent();
        assertThat(result.orElseThrow().suiteScores()).isEmpty();
    }
}
