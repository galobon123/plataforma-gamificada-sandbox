package ar.edu.utn.frc.tup.p4.grading.adapter.jenkins;

import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import ar.edu.utn.frc.tup.p4.grading.domain.port.TransientDispatchException;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The repository against a real Postgres: one row per job, lease of five minutes. */
class JenkinsDispatchRepositoryIntegrationTest extends AbstractPostgresMigrationTest {

    private static final String BASE = "https://jenkins.example";
    private static final String JOB = "grade";

    private static JdbcTemplate jdbc;
    private static JenkinsDispatchRepository repository;

    @BeforeAll
    static void init() {
        jdbc = new JdbcTemplate(new DriverManagerDataSource(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()));
        repository = new JenkinsDispatchRepository(jdbc);
    }

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM jenkins_dispatches");
    }

    @Test
    void twoThreadsInsertingTheSameJobCreateOneRow() throws Exception {
        final CountDownLatch start = new CountDownLatch(1);
        final ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            final Callable<Boolean> insert = () -> {
                start.await();
                return repository.insertIfAbsent(7L, BASE, JOB);
            };
            final Future<Boolean> first = pool.submit(insert);
            final Future<Boolean> second = pool.submit(insert);
            start.countDown();
            assertThat(List.of(first.get(), second.get())).containsExactlyInAnyOrder(true, false);
        } finally {
            pool.shutdownNow();
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM jenkins_dispatches", Integer.class)).isEqualTo(1);
    }

    @Test
    void findReturnsTheTargetFixedAtDispatchAndTheQueueItem() {
        repository.insertIfAbsent(8L, BASE, JOB);
        assertThat(repository.find(8L)).hasValueSatisfying(d -> {
            assertThat(d.baseUrl()).isEqualTo(BASE);
            assertThat(d.jenkinsJob()).isEqualTo(JOB);
            assertThat(d.queueItemId()).isNull();
            assertThat(d.buildNumber()).isNull();
        });

        repository.saveQueueItem(8L, 42L);

        assertThat(repository.find(8L).orElseThrow().queueItemId()).isEqualTo(42L);
        assertThat(repository.find(99L)).isEmpty();
    }

    @Test
    void anExpiredLeaseIsReclaimedOnce() {
        repository.insertIfAbsent(9L, BASE, JOB);
        assertThat(repository.reclaimExpired(9L)).isFalse();

        jdbc.update("UPDATE jenkins_dispatches SET claimed_at = CURRENT_TIMESTAMP - INTERVAL '6 minutes'"
                + " WHERE job_id = 9");

        assertThat(repository.reclaimExpired(9L)).isTrue();
        assertThat(repository.reclaimExpired(9L)).isFalse();
    }

    @Test
    void aDispatchedRowIsNeverReclaimed() {
        repository.insertIfAbsent(10L, BASE, JOB);
        repository.saveQueueItem(10L, 5L);
        jdbc.update("UPDATE jenkins_dispatches SET claimed_at = CURRENT_TIMESTAMP - INTERVAL '6 minutes'");

        assertThat(repository.reclaimExpired(10L)).isFalse();
    }

    @Test
    void aLateSaveNeverOverwritesTheQueueItemOfTheDispatcherThatReclaimed() {
        repository.insertIfAbsent(11L, BASE, JOB);
        assertThat(repository.saveQueueItem(11L, 1L)).isTrue();

        assertThat(repository.saveQueueItem(11L, 2L)).isFalse();

        assertThat(repository.find(11L).orElseThrow().queueItemId()).isEqualTo(1L);
    }

    @Test
    void releaseDeletesOnlyARowThatJenkinsNeverAccepted() {
        repository.insertIfAbsent(12L, BASE, JOB);
        repository.insertIfAbsent(13L, BASE, JOB);
        repository.saveQueueItem(13L, 5L);
        repository.insertIfAbsent(14L, BASE, JOB);
        jdbc.update("UPDATE jenkins_dispatches SET build_number = 3 WHERE job_id = 14");

        repository.release(12L);
        repository.release(13L);
        repository.release(14L);

        assertThat(repository.find(12L)).isEmpty();
        assertThat(repository.find(13L)).isPresent();
        assertThat(repository.find(14L)).isPresent();
    }

    @Test
    void theBuildNumberIsStoredOnceAndGivesTheRunId() {
        repository.insertIfAbsent(15L, BASE, JOB);
        repository.saveQueueItem(15L, 5L);
        assertThat(repository.find(15L).orElseThrow().runId()).isNull();

        repository.saveBuildNumber(15L, 7);
        repository.saveBuildNumber(15L, 8);

        assertThat(repository.find(15L).orElseThrow().runId()).isEqualTo("jenkins:grade#7");
    }

    @Test
    void queuedAtOfAMissingRowIsATransientFailure() {
        assertThatThrownBy(() -> repository.queuedAt(404L)).isInstanceOf(TransientDispatchException.class);
    }

    @Test
    void queuedAtIsTheClaimOfTheDispatch() {
        repository.insertIfAbsent(16L, BASE, JOB);
        jdbc.update("UPDATE jenkins_dispatches SET claimed_at = TIMESTAMPTZ '2030-01-01 10:00:00+00'"
                + " WHERE job_id = 16");

        assertThat(repository.queuedAt(16L)).isEqualTo(Instant.parse("2030-01-01T10:00:00Z"));
    }
}
