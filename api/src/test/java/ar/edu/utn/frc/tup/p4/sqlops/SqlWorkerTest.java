package ar.edu.utn.frc.tup.p4.sqlops;

import ar.edu.utn.frc.tup.p4.agent.run.DockerEngine;
import ar.edu.utn.frc.tup.p4.agent.run.RunException;
import ar.edu.utn.frc.tup.p4.agent.run.SqlContainerExecutor;
import ar.edu.utn.frc.tup.p4.sqlcontract.SqlJson;
import ar.edu.utn.frc.tup.p4.sqlcontract.SqlOperationInput;
import ar.edu.utn.frc.tup.p4.sqlcontract.SqlOperationResult;
import ar.edu.utn.frc.tup.p4.sqlops.adapter.SqlOperationProperties;
import ar.edu.utn.frc.tup.p4.sqlops.adapter.runner.SqlWorker;
import ar.edu.utn.frc.tup.p4.sqlops.domain.SqlOperationStore;
import ar.edu.utn.frc.tup.p4.sqlops.domain.SqlWorkRecord;
import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.transport.DockerHttpClient;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SqlWorkerTest {
    private static final String IMAGE = "fixture/sql@sha256:" + "a".repeat(64);
    private static final long WAIT_MS = 5000;
    private final SqlOperationStore store = mock(SqlOperationStore.class);
    private final SqlContainerExecutor executor = mock(SqlContainerExecutor.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final SqlWorker worker = new SqlWorker(store, new SqlOperationProperties(true, true, IMAGE,
            List.of("practical"), 1, 32, 2), meters, new DockerEngine(mock(DockerClient.class, Answers.RETURNS_DEEP_STUBS),
            mock(DockerClient.class), mock(DockerHttpClient.class)), executor);
    private final SqlOperationInput input = SqlOperationFixtures.input(UUID.randomUUID());

    @AfterEach
    void stop() {
        worker.close();
    }

    @Test
    void aWorkerWhoseCanaryFailsNeitherAdvertisesCapabilityNorClaimsWork() throws Exception {
        when(executor.execute(any(), eq(IMAGE))).thenReturn(result(SqlOperationResult.Status.INFRA_ERROR));
        worker.tick();
        verify(store, never()).heartbeat(any(), anyString(), any());
        verify(store, never()).claim(any(), any(), anyString(), anySet());
        assertThat(meters.counter("sandbox.sql.probe_failed").count()).isEqualTo(1);
    }

    @Test
    void aCanaryWithoutDockerAccessSaysWhatIsMissingAndNeverThrowsFromTheScheduler() throws Exception {
        when(executor.execute(any(), eq(IMAGE))).thenThrow(new RunException("docker daemon call failed: create",
                new java.io.UncheckedIOException(new java.net.SocketException("No such file or directory"))));
        ch.qos.logback.classic.Logger logger = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(SqlWorker.class);
        var appender = new ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        try {
            worker.tick();
            worker.tick();
        } finally {
            logger.detachAppender(appender);
        }
        var warnings = appender.list.stream().filter(event -> event.getLevel() == ch.qos.logback.classic.Level.WARN)
                .map(ch.qos.logback.classic.spi.ILoggingEvent::getFormattedMessage).toList();
        assertThat(warnings).singleElement().satisfies(line -> assertThat(line).contains("docker daemon call failed: create",
                "Docker proxy socket mounted", "APP_SQL_WORKER_ENABLED=false", "capability withheld"));
        verify(store, never()).heartbeat(any(), anyString(), any());
        assertThat(meters.counter("sandbox.sql.probe_failed").count()).isEqualTo(1);
    }

    @Test
    void aReadyWorkerPrunesOnlyHeartbeatsOlderThanTheRetentionAndCountsThem() throws Exception {
        when(executor.execute(any(), eq(IMAGE))).thenAnswer(invocation -> canary(invocation.getArgument(0)));
        when(store.prune(any())).thenReturn(3);
        Instant before = Instant.now();

        worker.tick();
        worker.tick();

        var cutoff = org.mockito.ArgumentCaptor.forClass(Instant.class);
        verify(store, times(1)).prune(cutoff.capture());
        assertThat(cutoff.getValue()).isBefore(before.minusSeconds(590)).isAfter(before.minusSeconds(610));
        assertThat(meters.counter("sandbox.sql.heartbeats_pruned").count()).isEqualTo(3);
    }

    @Test
    void theOldestQueuedAgeIsPublishedInSecondsAndIsZeroForAnEmptyQueue() {
        when(store.oldestQueued()).thenReturn(Optional.of(Instant.now().minusSeconds(120)), Optional.empty());
        var gauge = meters.get("sandbox.sql.oldest_queued_seconds").gauge();

        assertThat(gauge.value()).isBetween(119.0, 121.0);
        assertThat(gauge.value()).isZero();
    }

    @Test
    void anInfrastructureReportRequeuesWithinTheAttemptBudgetAndIsNeverStored() throws Exception {
        UUID lease = claimOnce();
        when(executor.execute(input, IMAGE, lease)).thenReturn(result(SqlOperationResult.Status.INFRA_ERROR));
        worker.tick();
        verify(store, timeout(WAIT_MS)).fail(input.operationId(), lease, 2);
        verify(store, never()).complete(any(), any(), any());
    }

    @Test
    void anInfrastructureFailureIsLoggedWithItsOperationAndCauseButNeverWithTheMaterial() throws Exception {
        UUID lease = claimOnce();
        when(executor.execute(input, IMAGE, lease)).thenThrow(new RunException("SQL container did not finish successfully: exit 43"));
        ch.qos.logback.classic.Logger logger = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(SqlWorker.class);
        var appender = new ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        try {
            worker.tick();
            verify(store, timeout(WAIT_MS)).fail(input.operationId(), lease, 2);
            awaitCount("infra_error");
        } finally {
            logger.detachAppender(appender);
        }
        List<String> lines = appender.list.stream().map(ch.qos.logback.classic.spi.ILoggingEvent::getFormattedMessage).toList();
        assertThat(lines).anySatisfy(line -> assertThat(line).contains(input.operationId().toString(), lease.toString(),
                "attempt 1/2", "exit 43"));
        assertThat(String.join("\n", lines)).doesNotContain("CREATE TABLE", "INSERT INTO", "SELECT id FROM t");
    }

    @Test
    void anUnexpectedFailureIsLoggedByItsClassOnlyBecauseItsMessageMayQuoteData() throws Exception {
        UUID lease = claimOnce();
        when(executor.execute(input, IMAGE, lease)).thenThrow(new IllegalStateException("row ana.secret@example.com"));
        ch.qos.logback.classic.Logger logger = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(SqlWorker.class);
        var appender = new ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        try {
            worker.tick();
            verify(store, timeout(WAIT_MS)).fail(input.operationId(), lease, 2);
            awaitCount("infra_error");
        } finally {
            logger.detachAppender(appender);
        }
        String log = appender.list.stream().map(ch.qos.logback.classic.spi.ILoggingEvent::getFormattedMessage)
                .reduce("", String::concat);
        assertThat(log).contains("IllegalStateException").doesNotContain("ana.secret");
        assertThat(appender.list).allSatisfy(event -> assertThat(event.getThrowableProxy()).isNull());
    }

    @Test
    void aResultThatLostItsLeaseIsCountedAsFencedRatherThanAsAnInfrastructureFailure() throws Exception {
        UUID lease = claimOnce();
        when(executor.execute(input, IMAGE, lease)).thenReturn(result(SqlOperationResult.Status.COMPLETED));
        worker.tick();
        verify(store, timeout(WAIT_MS)).complete(eq(input.operationId()), eq(lease), any());
        awaitCount("fenced");
        assertThat(meters.counter("sandbox.sql.executions", "outcome", "infra_error").count()).isZero();
        verify(store, never()).fail(any(), any(), eq(2));
    }

    @Test
    void durableCancellationInterruptsTheRunWithoutTakingTheWorkerOffline() throws Exception {
        UUID lease = claimOnce();
        CountDownLatch started = new CountDownLatch(1);
        when(executor.execute(input, IMAGE, lease)).thenAnswer(invocation -> {
            started.countDown();
            try {
                Thread.sleep(WAIT_MS * 2);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new RunException("interrupted while waiting", interrupted);
            }
            return result(SqlOperationResult.Status.COMPLETED);
        });
        worker.tick();
        assertThat(started.await(WAIT_MS, TimeUnit.MILLISECONDS)).isTrue();
        when(store.holds(eq(input.operationId()), any())).thenReturn(false);
        worker.tick();
        verify(store, timeout(WAIT_MS)).release(input.operationId(), lease);
        verify(store, never()).fail(any(), any(), anyInt());
        awaitCount("cancelled");
        worker.tick();
        verify(executor, times(1)).execute(any(), eq(IMAGE));
        verify(store, never()).complete(any(), any(), any());
    }

    @Test
    void shuttingDownMidRunReleasesTheLeaseWithoutConsumingAnInfrastructureAttempt() throws Exception {
        UUID lease = claimOnce();
        CountDownLatch started = new CountDownLatch(1);
        when(executor.execute(input, IMAGE, lease)).thenAnswer(invocation -> {
            started.countDown();
            try {
                Thread.sleep(WAIT_MS * 2);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new RunException("interrupted while waiting", interrupted);
            }
            return result(SqlOperationResult.Status.COMPLETED);
        });
        worker.tick();
        assertThat(started.await(WAIT_MS, TimeUnit.MILLISECONDS)).isTrue();
        worker.close();
        verify(store, timeout(WAIT_MS)).release(input.operationId(), lease);
        verify(store, never()).fail(any(), any(), anyInt());
    }

    @Test
    void closingWithdrawsCapabilityImmediatelyAndStopsClaiming() throws Exception {
        when(executor.execute(any(), eq(IMAGE))).thenReturn(result(SqlOperationResult.Status.COMPLETED));
        worker.close();
        worker.tick();
        verify(store).retire(any());
        verify(store, never()).heartbeat(any(), anyString(), any());
        verify(store, never()).claim(any(), any(), anyString(), anySet());
    }

    // The worker fences with the lease it drew; execution and failure use the lease stored on the claimed row.
    private UUID claimOnce() throws Exception {
        when(executor.execute(any(), eq(IMAGE))).thenAnswer(invocation -> canary(invocation.getArgument(0)));
        UUID lease = UUID.randomUUID();
        when(store.claim(any(), any(), eq(IMAGE), anySet())).thenReturn(Optional.of(new SqlWorkRecord(input.operationId(),
                "practical", input, IMAGE, SqlWorkRecord.State.RUNNING, lease, 1, null, Instant.now(), Instant.now())))
                .thenReturn(Optional.empty());
        when(store.holds(eq(input.operationId()), any())).thenReturn(true);
        return lease;
    }

    private static SqlOperationResult canary(SqlOperationInput probe) {
        return new SqlOperationResult(1, probe.operationId(), probe.engineVersion(), probe.exerciseSnapshot(),
                probe.responseSnapshot(), SqlOperationResult.Status.COMPLETED, SqlJson.MAPPER.valueToTree(Map.of("problems", List.of())));
    }

    private SqlOperationResult result(SqlOperationResult.Status status) {
        return new SqlOperationResult(1, input.operationId(), input.engineVersion(), input.exerciseSnapshot(),
                input.responseSnapshot(), status, SqlJson.MAPPER.valueToTree(Map.of("problems", List.of())));
    }

    private void awaitCount(String outcome) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(WAIT_MS);
        while (meters.counter("sandbox.sql.executions", "outcome", outcome).count() == 0 && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }
        assertThat(meters.counter("sandbox.sql.executions", "outcome", outcome).count()).isEqualTo(1);
    }
}
