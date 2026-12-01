package ar.edu.utn.frc.tup.p4.grading.adapter;

import ar.edu.utn.frc.tup.p4.grading.adapter.metrics.GradingCoordinatorMetrics;
import ar.edu.utn.frc.tup.p4.grading.adapter.persistence.GradingJobRepository;
import ar.edu.utn.frc.tup.p4.grading.adapter.persistence.GradingJobRepository.ReceivedJobRow;
import ar.edu.utn.frc.tup.p4.grading.domain.InvalidAgentResultException;
import ar.edu.utn.frc.tup.p4.grading.domain.StaleClaimException;
import ar.edu.utn.frc.tup.p4.grading.GradingProfileFixtures;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingConfigParser;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.GradingProfile;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.GradingProfileTestFixtures;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * HU-2.3-T4/T5: the score policy by agent status and the idempotent delivery.
 */
class ReceiveGradingResultTest {

    private static final long JOB = 7L;
    private static final String RUN = "run-1";
    private static final Instant CREATED_AT = Instant.parse("2026-10-19T10:00:00Z");
    private static final Instant CLAIMED_AT = Instant.parse("2026-10-19T10:00:05Z");
    private static final String CONFIG = "{\"schemaVersion\":1,\"profile\":\"java21-junit\","
            + "\"image\":\"runner-java21-junit@sha256:5896a2f441065c71d6006f1d2348507567794bfa\","
            + "\"suites\":[{\"id\":\"basicos\",\"name\":\"Basicos\",\"points\":100,"
            + "\"select\":{\"classes\":[\"ej4.BasicTest\"]},\"scoring\":\"proportional\"}]}";

    private final GradingJobRepository repository = mock(GradingJobRepository.class);
    private final GradingJobService service = mock(GradingJobService.class);
    private final GradingCoordinatorMetrics metrics = mock(GradingCoordinatorMetrics.class);
    private final ReceiveGradingResult receive =
            new ReceiveGradingResult(repository, service, GradingProfileFixtures.parser(), metrics);

    private static String result(final String status) {
        return "{\"status\":\"" + status + "\",\"compilation\":{\"status\":\"OK\"},"
                + "\"suites\":[{\"id\":\"basicos\",\"status\":\"COMPLETED\",\"discovered\":["
                + "{\"class_name\":\"ej4.BasicTest\",\"method_name\":\"a\"},"
                + "{\"class_name\":\"ej4.BasicTest\",\"method_name\":\"b\"}]}],"
                + "\"tests\":[{\"suite\":\"basicos\",\"class_name\":\"ej4.BasicTest\","
                + "\"method_name\":\"a\",\"tags\":[],\"status\":\"PASSED\"}]}";
    }

    private void jobIs(final String state, final String claimedRun) {
        final ReceivedJobRow row = mock(ReceivedJobRow.class);
        when(row.getState()).thenReturn(state);
        when(row.getClaimedRunId()).thenReturn(claimedRun);
        when(row.getGradingConfig()).thenReturn(CONFIG);
        when(row.getCreatedAt()).thenReturn(CREATED_AT);
        when(row.getClaimedAt()).thenReturn(CLAIMED_AT);
        when(repository.findReceivedJob(JOB)).thenReturn(Optional.of(row));
    }

    @ParameterizedTest
    @ValueSource(strings = {"COMPLETED", "TIMEOUT", "OOM"})
    @DisplayName("COMPLETED, TIMEOUT and OOM are scored; a missing test counts as NOT_RUN")
    void scoredStatusesAcceptTheComputedScore(final String status) {
        jobIs("RUNNING", RUN);

        receive.receive(JOB, RUN, result(status));

        verify(service).acceptResult(eq(JOB), eq(RUN), eq(result(status)),
                eq(new BigDecimal("50.00")), eq(new BigDecimal("100.00")));
        String expectedStatus = "OOM".equals(status) ? "MEMORY_LIMIT" : status;
        verify(metrics).recordJobLatency(CREATED_AT, CLAIMED_AT, expectedStatus);
    }

    @Test
    @DisplayName("a stored config whose points sum to 40 is scored and accepted without throwing")
    void storedConfigWithPointsNotSummingTo100ScoresAndAccepts() {
        final String config40 = "{\"schemaVersion\":1,\"profile\":\"java21-junit\","
                + "\"image\":\"runner-java21-junit@sha256:5896a2f441065c71d6006f1d2348507567794bfa\","
                + "\"suites\":[{\"id\":\"basicos\",\"name\":\"Basicos\",\"points\":40,"
                + "\"select\":{\"classes\":[\"ej4.BasicTest\"]},\"scoring\":\"proportional\"}]}";
        final ReceivedJobRow row = mock(ReceivedJobRow.class);
        when(row.getState()).thenReturn("RUNNING");
        when(row.getClaimedRunId()).thenReturn(RUN);
        when(row.getGradingConfig()).thenReturn(config40);
        when(row.getCreatedAt()).thenReturn(CREATED_AT);
        when(row.getClaimedAt()).thenReturn(CLAIMED_AT);
        when(repository.findReceivedJob(JOB)).thenReturn(Optional.of(row));

        receive.receive(JOB, RUN, result("COMPLETED"));

        verify(service).acceptResult(eq(JOB), eq(RUN), eq(result("COMPLETED")),
                eq(new BigDecimal("50.00")), eq(new BigDecimal("100.00")));
        verify(metrics).recordJobLatency(CREATED_AT, CLAIMED_AT, "COMPLETED");
    }

    @Test
    @DisplayName("a stored config with decimal points is scored and accepted with exact decimal scores")
    void storedConfigWithDecimalPointsScoresAndAccepts() {
        final String decimalConfig = "{\"schemaVersion\":1,\"profile\":\"java21-junit\","
                + "\"image\":\"runner-java21-junit@sha256:5896a2f441065c71d6006f1d2348507567794bfa\","
                + "\"suites\":["
                + "{\"id\":\"basicos\",\"name\":\"Basicos\",\"points\":33.33,\"select\":{\"classes\":[\"ej4.BasicTest\"]},\"scoring\":\"proportional\"},"
                + "{\"id\":\"extra\",\"name\":\"Extra\",\"points\":66.67,\"select\":{\"classes\":[\"ej4.BasicTest\"]},\"scoring\":\"proportional\"}"
                + "]}";
        final ReceivedJobRow row = mock(ReceivedJobRow.class);
        when(row.getState()).thenReturn("RUNNING");
        when(row.getClaimedRunId()).thenReturn(RUN);
        when(row.getGradingConfig()).thenReturn(decimalConfig);
        when(row.getCreatedAt()).thenReturn(CREATED_AT);
        when(row.getClaimedAt()).thenReturn(CLAIMED_AT);
        when(repository.findReceivedJob(JOB)).thenReturn(Optional.of(row));

        // basicos has 2 tests, 1 passed: 33.33 * 1 / 2 = 16.67
        // extra has 0 tests discovered: 0.00
        // total earned: 16.67, max: 100.00
        receive.receive(JOB, RUN, result("COMPLETED"));

        verify(service).acceptResult(eq(JOB), eq(RUN), eq(result("COMPLETED")),
                eq(new BigDecimal("16.67")), eq(new BigDecimal("100.00")));
        verify(metrics).recordJobLatency(CREATED_AT, CLAIMED_AT, "COMPLETED");
    }

    @ParameterizedTest
    @ValueSource(strings = {"INFRA_ERROR", "weird", ""})
    @DisplayName("INFRA_ERROR and unknown statuses are accepted without a score")
    void unscoredStatusesAcceptNullScore(final String status) {
        jobIs("RUNNING", RUN);

        receive.receive(JOB, RUN, result(status));

        verify(service).acceptResult(JOB, RUN, result(status), null, null);
        verify(metrics).recordJobLatency(CREATED_AT, CLAIMED_AT, "INTERNAL_ERROR");
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "   ", "not json", "{\"status\":"})
    @DisplayName("HU-3.1-T5: unreadable JSON is rejected before any read, nothing is accepted")
    void malformedJsonIsRejectedAndNothingIsAccepted(final String malformed) {
        jobIs("RUNNING", RUN);

        assertThatThrownBy(() -> receive.receive(JOB, RUN, malformed))
                .isInstanceOf(InvalidAgentResultException.class);

        verifyNoInteractions(service, repository, metrics);
    }

    private ReceivedJobRow row(final String state, final String claimedRun, final String config) {
        final ReceivedJobRow row = mock(ReceivedJobRow.class);
        when(row.getState()).thenReturn(state);
        when(row.getClaimedRunId()).thenReturn(claimedRun);
        when(row.getGradingConfig()).thenReturn(config);
        when(row.getCreatedAt()).thenReturn(CREATED_AT);
        when(row.getClaimedAt()).thenReturn(CLAIMED_AT);
        return row;
    }

    @Test
    @DisplayName("T5: a repeat of the run that completed the job is a no-op, nothing parsed or accepted")
    void repeatedDeliveryIsANoOp() {
        // Null config: parsing it would throw, so a clean return proves it was not touched.
        final ReceivedJobRow done = row("COMPLETED", RUN, null);
        when(repository.findReceivedJob(JOB)).thenReturn(Optional.of(done));

        assertThatCode(() -> receive.receive(JOB, RUN, result("COMPLETED"))).doesNotThrowAnyException();

        verifyNoInteractions(service, metrics);
    }

    @Test
    @DisplayName("T5: a race between two deliveries re-reads the row and ends as a no-op")
    void concurrentDeliveryLostTheRaceIsANoOp() {
        final ReceivedJobRow before = row("RUNNING", RUN, CONFIG);
        final ReceivedJobRow after = row("COMPLETED", RUN, CONFIG);
        when(repository.findReceivedJob(JOB)).thenReturn(Optional.of(before), Optional.of(after));
        doThrow(new StaleClaimException("stale")).when(service)
                .acceptResult(eq(JOB), eq(RUN), any(), any(), any());

        assertThatCode(() -> receive.receive(JOB, RUN, result("COMPLETED"))).doesNotThrowAnyException();
        verifyNoInteractions(metrics);
    }

    @Test
    @DisplayName("T5: a race lost to another run is still rejected")
    void concurrentDeliveryLostToAnotherRunIsRejected() {
        final ReceivedJobRow before = row("RUNNING", RUN, CONFIG);
        final ReceivedJobRow after = row("COMPLETED", "run-2", CONFIG);
        when(repository.findReceivedJob(JOB)).thenReturn(Optional.of(before), Optional.of(after));
        doThrow(new StaleClaimException("stale")).when(service)
                .acceptResult(eq(JOB), eq(RUN), any(), any(), any());

        assertThatThrownBy(() -> receive.receive(JOB, RUN, result("COMPLETED")))
                .isInstanceOf(StaleClaimException.class);
        verifyNoInteractions(metrics);
    }

    @ParameterizedTest
    @CsvSource(value = {"COMPLETED,run-2", "COMPLETED,", "RUNNING,run-2", "DISPATCHED,", "PENDING,"})
    @DisplayName("a delivery on a job that is not RUNNING with this run is rejected before parsing")
    void deliveryNotMatchingTheRowIsRejected(final String state, final String claimedRun) {
        // Null config: a parse attempt would throw GradingParseException instead.
        final ReceivedJobRow found = row(state, claimedRun, null);
        when(repository.findReceivedJob(JOB)).thenReturn(Optional.of(found));

        assertThatThrownBy(() -> receive.receive(JOB, RUN, result("COMPLETED")))
                .isInstanceOf(StaleClaimException.class);

        verifyNoInteractions(service, metrics);
    }

    @Test
    @DisplayName("an unknown job is rejected and nothing is accepted")
    void unknownJobIsRejected() {
        when(repository.findReceivedJob(JOB)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> receive.receive(JOB, RUN, result("COMPLETED")))
                .isInstanceOf(StaleClaimException.class);
        verifyNoInteractions(service, metrics);
    }

    @Test
    @DisplayName("result delivered after profile is deactivated in catalog is still scored")
    void resultDeliveredAfterProfileIsDeactivatedIsStillScored() {
        final GradingProfileFixtures.InMemoryGradingProfileCatalog catalog = GradingProfileFixtures.catalog();
        final GradingConfigParser customParser = GradingProfileFixtures.parser(catalog);
        final ReceiveGradingResult customReceive = new ReceiveGradingResult(repository, service, customParser, metrics);

        final GradingProfile inactive = GradingProfileFixtures.withoutMinimums(
                "java21-junit", "Java 21 + JUnit 5", false,
                GradingProfileFixtures.TEST_IMAGE, null, null,
                new BigDecimal("2.00"), 512, 120, 1024, 120, 1024,
                List.of(10, 20, 30, 60, 120), List.of(256, 512, 1024),
                GradingProfileTestFixtures.SEED.cardTypes(), null
        );
        catalog.register(inactive);

        jobIs("RUNNING", RUN);

        customReceive.receive(JOB, RUN, result("COMPLETED"));

        verify(service).acceptResult(eq(JOB), eq(RUN), eq(result("COMPLETED")),
                eq(new BigDecimal("50.00")), eq(new BigDecimal("100.00")));
        verify(metrics).recordJobLatency(CREATED_AT, CLAIMED_AT, "COMPLETED");
    }

    @Test
    @DisplayName("result delivered after profile maxima are lowered in catalog is still scored")
    void resultDeliveredAfterProfileMaximaLoweredIsStillScored() {
        final GradingProfileFixtures.InMemoryGradingProfileCatalog catalog = GradingProfileFixtures.catalog();
        final GradingConfigParser customParser = GradingProfileFixtures.parser(catalog);
        final ReceiveGradingResult customReceive = new ReceiveGradingResult(repository, service, customParser, metrics);

        final GradingProfile lowered = GradingProfileFixtures.withoutMinimums(
                "java21-junit", "Java 21 + JUnit 5", true,
                GradingProfileFixtures.TEST_IMAGE, null, null,
                new BigDecimal("2.00"), 512, 60, 512, 60, 512,
                List.of(10, 20, 60), List.of(256, 512),
                GradingProfileTestFixtures.SEED.cardTypes(), null
        );
        catalog.register(lowered);

        final String configWithHigherLimits = "{\"schemaVersion\":1,\"profile\":\"java21-junit\","
                + "\"limits\":{\"timeoutSec\":100,\"memoryMb\":768},"
                + "\"suites\":[{\"id\":\"basicos\",\"name\":\"Basicos\",\"points\":100,"
                + "\"select\":{\"classes\":[\"ej4.BasicTest\"]},\"scoring\":\"proportional\"}]}";

        final ReceivedJobRow row = mock(ReceivedJobRow.class);
        when(row.getState()).thenReturn("RUNNING");
        when(row.getClaimedRunId()).thenReturn(RUN);
        when(row.getGradingConfig()).thenReturn(configWithHigherLimits);
        when(row.getCreatedAt()).thenReturn(CREATED_AT);
        when(row.getClaimedAt()).thenReturn(CLAIMED_AT);
        when(repository.findReceivedJob(JOB)).thenReturn(Optional.of(row));

        customReceive.receive(JOB, RUN, result("COMPLETED"));

        verify(service).acceptResult(eq(JOB), eq(RUN), eq(result("COMPLETED")),
                eq(new BigDecimal("50.00")), eq(new BigDecimal("100.00")));
        verify(metrics).recordJobLatency(CREATED_AT, CLAIMED_AT, "COMPLETED");
    }
    @Test
    void recordsResultWithExecutorKindStatusAndCauseWhenCompleted() {
        jobIs("RUNNING", RUN);
        when(repository.findReceivedJob(JOB).get().getExecutorKind()).thenReturn("GITHUB_ACTIONS");

        receive.receive(JOB, RUN, result("COMPLETED"));

        verify(metrics).recordResult("GITHUB_ACTIONS", "COMPLETED", "none");
    }

    @Test
    void recordsResultWithExecutorKindStatusAndCauseWhenInfraError() {
        jobIs("RUNNING", RUN);
        when(repository.findReceivedJob(JOB).get().getExecutorKind()).thenReturn("JENKINS");
        final String infraResult = "{\"status\":\"INFRA_ERROR\",\"cause\":{\"code\":\"results_missing\",\"detail\":\"no file\"}}";

        receive.receive(JOB, RUN, infraResult);

        verify(metrics).recordResult("JENKINS", "INTERNAL_ERROR", "results_missing");
    }


    private static String infraError(final String code) {
        return "{\"status\":\"INFRA_ERROR\",\"cause\":{\"code\":\"" + code + "\",\"detail\":\"x\"}}";
    }

    private void jobWithInfraRetries(final int infraRetries) {
        final ReceivedJobRow row = row("RUNNING", RUN, CONFIG);
        when(row.getInfraRetryCount()).thenReturn(infraRetries);
        when(repository.findReceivedJob(JOB)).thenReturn(Optional.of(row));
    }

    @ParameterizedTest
    @ValueSource(strings = {"runner_unavailable", "download_failed", "result_not_delivered",
            "run_folder_unavailable", "wall_clock_exceeded"})
    @DisplayName("#555: a retryable INFRA_ERROR on a job never retried goes back to PENDING, nothing is accepted")
    void retryableInfraErrorIsRequeuedOnce(final String code) {
        final ReceivedJobRow jobRow = row("RUNNING", RUN, CONFIG);
        when(jobRow.getInfraRetryCount()).thenReturn(0);
        when(jobRow.getExecutorKind()).thenReturn("GITHUB_ACTIONS");
        when(repository.findReceivedJob(JOB)).thenReturn(Optional.of(jobRow));
        when(service.retryInfraError(JOB, RUN)).thenReturn(true);

        receive.receive(JOB, RUN, infraError(code));

        verify(service).retryInfraError(JOB, RUN);
        verify(service, never()).acceptResult(any(Long.class), any(), any(), any(), any());
        // PR #597: the attempt that gets requeued is still an observed result, not silence.
        verify(metrics).recordJobLatency(CREATED_AT, CLAIMED_AT, "INTERNAL_ERROR");
        verify(metrics).recordResult("GITHUB_ACTIONS", "INTERNAL_ERROR", code);
    }

    @Test
    @DisplayName("#555: the second retryable INFRA_ERROR is final: accepted as INTERNAL_ERROR")
    void secondInfraErrorIsFinal() {
        jobWithInfraRetries(1);
        final String json = infraError("runner_unavailable");

        receive.receive(JOB, RUN, json);

        verify(service, never()).retryInfraError(any(Long.class), any());
        verify(service).acceptResult(JOB, RUN, json, null, null);
    }

    @ParameterizedTest
    @ValueSource(strings = {"internal_error", "manifest_rejected", "runner_failed", "results_invalid"})
    @DisplayName("#555: a non-retryable cause is final on the first INFRA_ERROR")
    void nonRetryableCauseIsFinal(final String code) {
        jobWithInfraRetries(0);
        final String json = infraError(code);

        receive.receive(JOB, RUN, json);

        verify(service, never()).retryInfraError(any(Long.class), any());
        verify(service).acceptResult(JOB, RUN, json, null, null);
    }

    @Test
    @DisplayName("#555: when the requeue loses the race the delivery falls back to the normal acceptance")
    void lostRequeueFallsBackToAcceptance() {
        jobWithInfraRetries(0);
        when(service.retryInfraError(JOB, RUN)).thenReturn(false);
        final String json = infraError("download_failed");

        receive.receive(JOB, RUN, json);

        verify(service).acceptResult(JOB, RUN, json, null, null);
    }
}
