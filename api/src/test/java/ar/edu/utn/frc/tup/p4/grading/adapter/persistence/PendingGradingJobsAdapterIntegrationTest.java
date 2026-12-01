package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import ar.edu.utn.frc.tup.p4.TestOrganizationIds;
import ar.edu.utn.frc.tup.p4.executions.domain.DryRunDraft;
import ar.edu.utn.frc.tup.p4.executions.domain.GradingInputs;
import ar.edu.utn.frc.tup.p4.grading.domain.GradingJob;
import ar.edu.utn.frc.tup.p4.executions.domain.GradingJobState;
import ar.edu.utn.frc.tup.p4.executions.domain.RepoRef;
import ar.edu.utn.frc.tup.p4.grading.domain.port.PendingGradingJobs;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * HU-2.3-T1 against real PostgreSQL: the read adapter of the coordinator
 * returns PENDING rows of {@code grading_job} in FIFO order, bounded by
 * the batch size, and re-claims one of them by id and listed retry_count (issue #259). Running through the app context with the app datasource
 * role also proves that role can read the table.
 */
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class PendingGradingJobsAdapterIntegrationTest extends AbstractPostgresMigrationTest {

    private static final String SHA = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";

    private static final int BATCH = 10;

    private static final String DRAFT = "schemaVersion: 1\nprofile: java21-junit\n";

    @Autowired
    private PendingGradingJobs pendingJobs;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private GradingJobRepository repository;

    @DynamicPropertySource
    static void datasourceProperties(final DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.datasource.driverClassName", () -> "org.postgresql.Driver");
        registry.add("spring.jpa.database-platform", () -> "org.hibernate.dialect.PostgreSQLDialect");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        registry.add("spring.jpa.defer-datasource-initialization", () -> "false");
    }

    @BeforeEach
    void cleanTable() {
        jdbcTemplate.update("DELETE FROM grading_job");
    }

    @Test
    void returnsOnlyPendingJobs() {
        insertJob("DISPATCHED");
        long pending = insertJob("PENDING");

        List<GradingJob> result = pendingJobs.fetchPending(BATCH);

        assertThat(result).extracting(GradingJob::getJobId).containsExactly(pending);
        assertThat(result.get(0).getState()).isEqualTo(GradingJobState.PENDING);
    }

    @Test
    void returnsJobsInFifoOrderByJobId() {
        long first = insertJob("PENDING");
        long second = insertJob("PENDING");
        long third = insertJob("PENDING");

        assertThat(pendingJobs.fetchPending(BATCH))
                .extracting(GradingJob::getJobId)
                .containsExactly(first, second, third);
    }

    @Test
    void respectsTheBatchSize() {
        long first = insertJob("PENDING");
        long second = insertJob("PENDING");
        insertJob("PENDING");

        assertThat(pendingJobs.fetchPending(2))
                .extracting(GradingJob::getJobId)
                .containsExactly(first, second);
    }

    @Test
    void returnsAnEmptyListWhenNothingIsPending() {
        insertJob("COMPLETED");

        assertThat(pendingJobs.fetchPending(BATCH)).isNotNull().isEmpty();
    }

    @Test
    void mapsJobIdAndExecutionId() {
        UUID executionId = UUID.randomUUID();
        long jobId = insertJob("PENDING", executionId);

        GradingJob job = pendingJobs.fetchPending(BATCH).get(0);

        assertThat(job.getJobId()).isEqualTo(jobId);
        assertThat(job.getExecutionId()).isEqualTo(executionId);
    }

    @Test
    void mapsTheInputsToFetch() {
        insertJob("PENDING");

        GradingJob job = pendingJobs.fetchPending(BATCH).get(0);

        assertThat(job.getInputs().source()).isEqualTo(new RepoRef("owner/app", SHA));
        assertThat(job.getInputs().tests()).isEqualTo(new RepoRef("owner/tests", SHA));
        assertThat(job.getInputs().testsPath()).isEqualTo("ej1");
    }

    @Test
    void mapsTheRetryCountOfTheClaimedJob() {
        long jobId = insertJob("PENDING");
        jdbcTemplate.update("UPDATE grading_job SET retry_count = 2 WHERE job_id = ?", jobId);

        assertThat(pendingJobs.fetchPending(BATCH).get(0).getRetryCount()).isEqualTo(2);
    }

    @Test
    void twoConcurrentTransactionsNeverTakeTheSameJob() throws Exception {
        List<Long> ids = insertPending(5);
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        CountDownLatch firstHoldsLocks = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);

        CompletableFuture<List<Long>> first = CompletableFuture.supplyAsync(() -> tx.execute(status -> {
            List<Long> taken = jobIds(pendingJobs.fetchPending(2));
            firstHoldsLocks.countDown();
            await(releaseFirst);
            return taken;
        }));
        assertThat(firstHoldsLocks.await(10, TimeUnit.SECONDS)).isTrue();
        List<Long> second = tx.execute(status -> jobIds(pendingJobs.fetchPending(2)));
        releaseFirst.countDown();

        List<Long> all = new ArrayList<>(first.get(10, TimeUnit.SECONDS));
        all.addAll(second);
        assertThat(all).doesNotHaveDuplicates().containsExactlyInAnyOrderElementsOf(ids.subList(0, 4));
        assertThat(first.get()).containsExactlyElementsOf(ids.subList(0, 2));
        assertThat(second).containsExactlyElementsOf(ids.subList(2, 4));
    }

    @Test
    void jobsLockedByAnOpenTransactionAreSkippedNotAwaited() throws Exception {
        List<Long> ids = insertPending(3);
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        CountDownLatch firstHoldsLocks = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);

        CompletableFuture<List<Long>> first = CompletableFuture.supplyAsync(() -> tx.execute(status -> {
            List<Long> taken = jobIds(pendingJobs.fetchPending(3));
            firstHoldsLocks.countDown();
            await(releaseFirst);
            return taken;
        }));
        assertThat(firstHoldsLocks.await(10, TimeUnit.SECONDS)).isTrue();
        List<Long> second = CompletableFuture
                .supplyAsync(() -> tx.execute(status -> jobIds(pendingJobs.fetchPending(3))))
                .get(5, TimeUnit.SECONDS);
        releaseFirst.countDown();

        assertThat(first.get(10, TimeUnit.SECONDS)).containsExactlyElementsOf(ids);
        assertThat(second).isEmpty();
    }

    @Test
    void claimReturnsThePendingJobWithItsInputsAndRetryCount() {
        long jobId = insertJob("PENDING");
        jdbcTemplate.update("UPDATE grading_job SET retry_count = 3 WHERE job_id = ?", jobId);

        GradingJob job = pendingJobs.claim(jobId, 3, 0).orElseThrow();

        assertThat(job.getJobId()).isEqualTo(jobId);
        assertThat(job.getState()).isEqualTo(GradingJobState.PENDING);
        assertThat(job.getInputs().source()).isEqualTo(new RepoRef("owner/app", SHA));
        assertThat(job.getInputs().testsPath()).isEqualTo("ej1");
        assertThat(job.getRetryCount()).isEqualTo(3);
    }

    @Test
    void claimReturnsTheDraftOfADryRunJob() {
        long jobId = insertDryRunJob(DRAFT);

        GradingJob claimed = pendingJobs.claim(jobId, 0, 0).orElseThrow();
        GradingJob listed = onlyJob(pendingJobs.fetchPending(BATCH));

        assertThat(claimed.isDryRun()).isTrue();
        assertThat(claimed.getDraftConfig()).isEqualTo(DRAFT);
        assertThat(listed.isDryRun()).isTrue();
        assertThat(listed.getDraftConfig()).isEqualTo(DRAFT);
    }

    @Test
    void claimReturnsNullDraftForARealJob() {
        long jobId = insertJob("PENDING");

        GradingJob claimed = pendingJobs.claim(jobId, 0, 0).orElseThrow();
        GradingJob listed = onlyJob(pendingJobs.fetchPending(BATCH));

        assertThat(claimed.isDryRun()).isFalse();
        assertThat(claimed.getDraftConfig()).isNull();
        assertThat(listed.isDryRun()).isFalse();
        assertThat(listed.getDraftConfig()).isNull();
    }

    @Test
    void claimIsEmptyForAJobThatAlreadyLeftPending() {
        long jobId = insertJob("DISPATCHED");

        assertThat(pendingJobs.claim(jobId, 0, 0)).isEmpty();
    }

    @Test
    void claimIsEmptyForAnUnknownJob() {
        assertThat(pendingJobs.claim(Long.MAX_VALUE, 0, 0)).isEmpty();
    }

    @ParameterizedTest(name = "retry_count {0} at listing time")
    @ValueSource(ints = {0, 2})
    @DisplayName("a listing taken before another coordinator's counted retry cannot claim the job again")
    void staleListingCannotRetryAJobAnotherCoordinatorAlreadyRetried(final int retriesAtListing) {
        long jobId = insertJob("PENDING");
        jdbcTemplate.update("UPDATE grading_job SET retry_count = ? WHERE job_id = ?", retriesAtListing, jobId);
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        GradingJob listedByA = onlyJob(tx.execute(status -> pendingJobs.fetchPending(BATCH)));
        GradingJob listedByB = onlyJob(tx.execute(status -> pendingJobs.fetchPending(BATCH)));

        // A claims J, its download fails transiently, the attempt is counted and committed.
        tx.executeWithoutResult(status -> {
            assertThat(pendingJobs.claim(listedByA.getJobId(), listedByA.getRetryCount(), listedByA.getDispatchRetryCount())).isPresent();
            repository.incrementRetryCount(jobId, 0L);
        });
        boolean claimedByB = Boolean.TRUE.equals(tx.execute(status ->
                pendingJobs.claim(listedByB.getJobId(), listedByB.getRetryCount(), listedByB.getDispatchRetryCount()).isPresent()));

        assertThat(claimedByB).isFalse();
        assertThat(jdbcTemplate.queryForMap(
                "SELECT state, retry_count FROM grading_job WHERE job_id = ?", jobId))
                .containsEntry("state", "PENDING")
                .containsEntry("retry_count", retriesAtListing + 1);
    }

    @Test
    void claimReturnsTheDispatchRetryCountOfTheListing() {
        long jobId = insertJob("PENDING");
        jdbcTemplate.update("UPDATE grading_job SET dispatch_retry_count = 2 WHERE job_id = ?", jobId);

        GradingJob listed = onlyJob(pendingJobs.fetchPending(BATCH));
        GradingJob claimed = pendingJobs.claim(jobId, 0, 2).orElseThrow();

        assertThat(listed.getDispatchRetryCount()).isEqualTo(2);
        assertThat(claimed.getDispatchRetryCount()).isEqualTo(2);
        assertThat(claimed.getRetryCount()).isZero();
    }

    @Test
    @DisplayName("a job parked until later is neither listed nor claimed before its wait is over")
    void aParkedJobIsSkippedUntilItsWaitIsOver() {
        long parked = insertJob("PENDING");
        long ready = insertJob("PENDING");
        jdbcTemplate.update("UPDATE grading_job SET next_retry_at = CURRENT_TIMESTAMP + INTERVAL '1 hour' "
                + "WHERE job_id = ?", parked);
        jdbcTemplate.update("UPDATE grading_job SET next_retry_at = CURRENT_TIMESTAMP - INTERVAL '1 second' "
                + "WHERE job_id = ?", ready);

        assertThat(jobIds(pendingJobs.fetchPending(BATCH))).containsExactly(ready);
        assertThat(pendingJobs.claim(parked, 0, 0)).isEmpty();
        assertThat(pendingJobs.claim(ready, 0, 0)).isPresent();
    }

    @Test
    @DisplayName("a claimed job carries its creation instant, listed or claimed by id (#545)")
    void aClaimedJobCarriesItsCreationInstant() {
        long jobId = insertJob("PENDING");

        assertThat(onlyJob(pendingJobs.fetchPending(BATCH)).getCreatedAt()).isNotNull();
        assertThat(pendingJobs.claim(jobId, 0, 0)).get().extracting(GradingJob::getCreatedAt).isNotNull();
    }

    @Test
    @DisplayName("a listing taken before a counted dispatch retry cannot claim the job again")
    void staleListingCannotClaimAJobWhoseDispatchRetryWasCounted() {
        long jobId = insertJob("PENDING");
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        GradingJob listedByA = onlyJob(tx.execute(status -> pendingJobs.fetchPending(BATCH)));
        GradingJob listedByB = onlyJob(tx.execute(status -> pendingJobs.fetchPending(BATCH)));

        // A claims J, its dispatch fails transiently, the attempt is counted with no wait.
        tx.executeWithoutResult(status -> {
            assertThat(pendingJobs.claim(listedByA.getJobId(), listedByA.getRetryCount(),
                    listedByA.getDispatchRetryCount())).isPresent();
            repository.incrementDispatchRetryCount(jobId, 0L);
        });
        boolean claimedByB = Boolean.TRUE.equals(tx.execute(status -> pendingJobs.claim(listedByB.getJobId(),
                listedByB.getRetryCount(), listedByB.getDispatchRetryCount()).isPresent()));

        assertThat(claimedByB).isFalse();
        assertThat(jdbcTemplate.queryForMap(
                "SELECT retry_count, dispatch_retry_count FROM grading_job WHERE job_id = ?", jobId))
                .containsEntry("retry_count", 0)
                .containsEntry("dispatch_retry_count", 1);
    }

    @Test
    void claimSkipsAJobLockedByAnotherTransactionInsteadOfWaiting() throws Exception {
        long jobId = insertJob("PENDING");
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        CountDownLatch firstHoldsLock = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);

        CompletableFuture<Boolean> first = CompletableFuture.supplyAsync(() -> tx.execute(status -> {
            boolean taken = pendingJobs.claim(jobId, 0, 0).isPresent();
            firstHoldsLock.countDown();
            await(releaseFirst);
            return taken;
        }));
        assertThat(firstHoldsLock.await(10, TimeUnit.SECONDS)).isTrue();
        boolean second = CompletableFuture
                .supplyAsync(() -> tx.execute(status -> pendingJobs.claim(jobId, 0, 0).isPresent()))
                .get(5, TimeUnit.SECONDS);
        releaseFirst.countDown();

        assertThat(first.get(10, TimeUnit.SECONDS)).isTrue();
        assertThat(second).isFalse();
    }

    private static void await(final CountDownLatch latch) {
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static GradingJob onlyJob(final List<GradingJob> jobs) {
        assertThat(jobs).hasSize(1);
        return jobs.get(0);
    }

    private static List<Long> jobIds(final List<GradingJob> jobs) {
        return jobs.stream().map(GradingJob::getJobId).toList();
    }

    private List<Long> insertPending(final int count) {
        List<Long> ids = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            ids.add(insertJob("PENDING"));
        }
        return ids;
    }

    private long insertDryRunJob(final String draft) {
        UUID dryRunId = UUID.randomUUID();
        final DryRunDraft dryRun = new DryRunDraft(dryRunId, "java21-junit", new GradingInputs(
                new RepoRef("owner/app", SHA), new RepoRef("owner/tests", SHA), "ej1"),
                draft, "c".repeat(64), "teacher-1", TestOrganizationIds.ORGANIZATION_ID);
        repository.save(GradingJobEntity.pendingDryRun(dryRun, 1L));
        return jdbcTemplate.queryForObject(
                "SELECT job_id FROM grading_job WHERE execution_id = ?::uuid", Long.class, dryRunId);
    }

    private long insertJob(final String state) {
        return insertJob(state, UUID.randomUUID());
    }

    private long insertJob(final String state, final UUID executionId) {
        jdbcTemplate.update(
                "INSERT INTO grading_job (organization_id, execution_id, attempt_id, source_repo, source_sha, "
                        + "tests_repo, tests_sha, tests_path, profile_id, state, pipeline_target_id) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?::uuid, ?, 'owner/app', ?, 'owner/tests', ?, 'ej1', "
                        + "'java21-junit', ?, 1)",
                executionId, "attempt-" + executionId, SHA, SHA, state);
        return jdbcTemplate.queryForObject(
                "SELECT job_id FROM grading_job WHERE execution_id = ?::uuid",
                Long.class, executionId);
    }
}
