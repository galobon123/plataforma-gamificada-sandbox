package ar.edu.utn.frc.tup.p4.grading.usecase;

import ar.edu.utn.frc.tup.p4.grading.domain.JobAlreadyClaimedException;
import ar.edu.utn.frc.tup.p4.grading.domain.JobClaim;
import ar.edu.utn.frc.tup.p4.grading.domain.JobNotReadyException;
import ar.edu.utn.frc.tup.p4.grading.domain.JobNotServableException;
import ar.edu.utn.frc.tup.p4.grading.GradingProfileFixtures;
import ar.edu.utn.frc.tup.p4.grading.adapter.JacksonManifestWireSize;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.GradingJobNotFoundException;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.GradingManifest;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestInputs;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.GradingProfile;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.GradingProfileTestFixtures;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestUnavailableException;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingJobClaims;
import ar.edu.utn.frc.tup.p4.shared.security.JobTokenAlreadyUsedException;
import ar.edu.utn.frc.tup.p4.shared.security.JobTokenUsage;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ClaimGradingJobTest {

    private static final String IMAGE = "ghcr.io/test/runner@sha256:" + "a".repeat(64);
    private static final GradingProfile PROFILE = GradingProfileFixtures.withoutMinimums(
            "java21-junit", "Java 21 + JUnit 5", true, IMAGE, null, null,
            new BigDecimal("2"), 512, 90, 768, 120, 1024,
            List.of(10, 20, 30, 60, 90, 120), List.of(256, 512, 768, 1024),
            GradingProfileTestFixtures.SEED.cardTypes(), null);
    private static final Instant NOW = Instant.parse("2026-05-06T07:08:09Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final long JOB = 42L;

    private static final String YML = """
            schemaVersion: 1
            profile: java21-junit
            image: %s
            suites:
              - id: basicos
                name: Basicos
                points: 100
                select:
                  classes: [ej4.BasicTest]
                scoring: proportional
            """.formatted(IMAGE);

    private final FakeClaims claims = new FakeClaims();

    private int builds;

    private static String configJson() throws Exception {
        return new ObjectMapper().writeValueAsString(new Yaml(new SafeConstructor(new LoaderOptions())).load(YML));
    }

    private ClaimGradingJob useCase(final ManifestInputs inputs) {
        return useCase(inputs, null);
    }

    private ClaimGradingJob useCase(final ManifestInputs inputs, final JobTokenUsage tokenUsage) {
        final BuildGradingManifest build = new BuildGradingManifest(
                id -> {
                    builds++;
                    return id == inputs.jobId() ? Optional.of(inputs) : Optional.empty();
                },
                GradingProfileFixtures.parser(), GradingProfileFixtures.catalog(PROFILE),
                new JacksonManifestWireSize(), 1_048_576, 10_485_760L);
        return new ClaimGradingJob(build, claims, CLOCK, tokenUsage);
    }

    private ClaimGradingJob validJob() throws Exception {
        return useCase(new ManifestInputs(JOB, "java21-junit", "ej4", configJson()));
    }

    private static Optional<JobClaim> claim(final String state, final String runId) {
        return Optional.of(new JobClaim(state, runId));
    }

    private static Optional<JobClaim> claim(final String state, final String runId, final String workflowRunId) {
        return Optional.of(new JobClaim(state, runId, workflowRunId));
    }

    @Test
    void dispatchedJobForAnotherRunThrowsAlreadyClaimedWithoutBuildOrClaim() throws Exception {
        claims.willRead(claim("DISPATCHED", null, "run-2"));

        assertThatThrownBy(() -> validJob().claim(JOB, "run-1", 1))
                .isInstanceOf(JobAlreadyClaimedException.class);
        assertThat(builds).isZero();
        assertThat(claims.calls).isEmpty();
        assertThat(claims.reads).isEqualTo(1);
    }

    @Test
    void dispatchedJobMatchingWorkflowRunWinsClaim() throws Exception {
        claims.winNext = true;
        claims.willRead(claim("DISPATCHED", null, "run-1"));

        final GradingManifest manifest = validJob().claim(JOB, "run-1", 1);

        assertThat(manifest.jobId()).isEqualTo("42");
        assertThat(claims.calls).containsExactly("42/run-1/1/" + NOW);
        assertThat(claims.budgets).containsOnlyNulls().hasSize(1);
        assertThat(claims.reads).isEqualTo(1);
    }

    @Test
    void winningTheClaimReturnsTheManifest() throws Exception {
        claims.winNext = true;
        claims.willRead(claim("DISPATCHED", null, "run-1"));

        final GradingManifest manifest = validJob().claim(JOB, "run-1", 3);

        assertThat(manifest.jobId()).isEqualTo("42");
        assertThat(claims.calls).containsExactly("42/run-1/3/" + NOW);
        assertThat(claims.reads).isEqualTo(1);
    }

    @Test
    void aSuccessfulClaimConsumesItsPerJobTokenOnce() throws Exception {
        claims.winNext = true;
        claims.willRead(claim("DISPATCHED", null, "run-1"));
        final List<String> consumptions = new ArrayList<>();
        final JobTokenUsage tokenUsage = (jti, at) -> {
            consumptions.add(jti + "/" + at);
            return true;
        };
        final String tokenId = "00000000-0000-0000-0000-000000000123";

        assertThat(useCase(new ManifestInputs(JOB, "java21-junit", "ej4", configJson()), tokenUsage)
                .claim(JOB, "run-1", 1, tokenId).jobId()).isEqualTo("42");

        assertThat(consumptions).containsExactly(tokenId + "/" + NOW);
    }

    @Test
    void aClaimWithAnAlreadyConsumedTokenFailsInsteadOfReturningTheManifest() throws Exception {
        claims.winNext = true;
        claims.willRead(claim("DISPATCHED", null, "run-1"));
        final JobTokenUsage tokenUsage = (jti, at) -> false;

        assertThatThrownBy(() -> useCase(new ManifestInputs(JOB, "java21-junit", "ej4", configJson()), tokenUsage)
                .claim(JOB, "run-1", 1, "00000000-0000-0000-0000-000000000123"))
                .isInstanceOf(JobTokenAlreadyUsedException.class);
    }

    @Test
    void anUnavailableManifestNeverAttemptsTheClaim() {
        claims.willRead(claim("DISPATCHED", null, "run-1"));
        final ClaimGradingJob useCase = useCase(new ManifestInputs(JOB, "java21-junit", "ej4", null));

        assertThatThrownBy(() -> useCase.claim(JOB, "run-1", 1)).isInstanceOf(ManifestUnavailableException.class);
        assertThat(claims.calls).isEmpty();
        assertThat(claims.reads).isEqualTo(1);
    }

    @Test
    void aMissingJobNeverBuildsNorAttemptsTheClaim() throws Exception {
        claims.willRead(Optional.empty());

        assertThatThrownBy(() -> validJob().claim(7L, "run-1", 1)).isInstanceOf(GradingJobNotFoundException.class);
        assertThat(claims.calls).isEmpty();
        assertThat(builds).isZero();
    }

    @Test
    void theSameRunOnAnotherAttemptGetsTheSameManifestWithoutAnotherUpdate() throws Exception {
        claims.winNext = false;
        claims.willRead(claim("RUNNING", "run-1"));

        final GradingManifest manifest = validJob().claim(JOB, "run-1", 2);

        assertThat(manifest.jobId()).isEqualTo("42");
        assertThat(claims.calls).isEmpty();
        assertThat(claims.reads).isEqualTo(1);
    }

    @Test
    void pendingJobIsNotReadyWithoutBuildOrUpdate() throws Exception {
        claims.willRead(claim("PENDING", null));

        assertThatThrownBy(() -> validJob().claim(JOB, "run-1", 1)).isInstanceOf(JobNotReadyException.class);
        assertThat(builds).isZero();
        assertThat(claims.calls).isEmpty();
    }

    @Test
    void eachTerminalStateIsNotServableWithoutBuild() throws Exception {
        for (final String state : new String[] {"COMPLETED", "INFRA_FAILED", "TIMED_OUT"}) {
            for (final String requester : new String[] {"run-1", "run-2"}) {
                claims.willRead(claim(state, "run-1"));

                assertThatThrownBy(() -> validJob().claim(JOB, requester, 1))
                        .as("%s asked by %s", state, requester)
                        .isInstanceOf(JobNotServableException.class);
            }
        }
        assertThat(builds).isZero();
        assertThat(claims.calls).isEmpty();
    }

    @Test
    void runningByAnotherRunIsAlreadyClaimedWithoutBuild() throws Exception {
        claims.willRead(claim("RUNNING", "run-1"));

        assertThatThrownBy(() -> validJob().claim(JOB, "run-2", 1))
                .isInstanceOf(JobAlreadyClaimedException.class)
                .hasMessageNotContaining("run-1");
        assertThat(builds).isZero();
        assertThat(claims.calls).isEmpty();
    }

    @Test
    void raceReReadRunningByOtherIsAlreadyClaimed() throws Exception {
        claims.willRead(claim("DISPATCHED", null), claim("RUNNING", "jenkins:grade#1"));

        assertThatThrownBy(() -> validJob().claim(JOB, "jenkins:grade#2", 1))
                .isInstanceOf(JobAlreadyClaimedException.class);
        assertThat(claims.calls).hasSize(1);
    }

    @Test
    void dispatchedJobWithoutRunIdRejectsANonJenkinsRunWithoutBuildOrClaim() throws Exception {
        claims.willRead(claim("DISPATCHED", null));

        assertThatThrownBy(() -> validJob().claim(JOB, "123456", 1))
                .isInstanceOf(JobAlreadyClaimedException.class);
        assertThat(builds).isZero();
        assertThat(claims.calls).isEmpty();
        assertThat(claims.reads).isEqualTo(1);
    }

    @Test
    void raceReReadTerminalIsNotServable() throws Exception {
        claims.willRead(claim("DISPATCHED", null, "run-1"), claim("COMPLETED", "run-1"));

        assertThatThrownBy(() -> validJob().claim(JOB, "run-1", 1)).isInstanceOf(JobNotServableException.class);
    }

    @Test
    void raceReReadSameRunReturnsManifest() throws Exception {
        claims.willRead(claim("DISPATCHED", null, "run-1"), claim("RUNNING", "run-1"));

        assertThat(validJob().claim(JOB, "run-1", 1).jobId()).isEqualTo("42");
    }

    @Test
    void raceReReadMissingIsNotFound() throws Exception {
        claims.willRead(claim("DISPATCHED", null, "run-1"), Optional.empty());

        assertThatThrownBy(() -> validJob().claim(JOB, "run-1", 1)).isInstanceOf(GradingJobNotFoundException.class);
    }

    @Test
    void raceReReadStillDispatchedIsNotReady() throws Exception {
        claims.willRead(claim("DISPATCHED", null, "run-1"), claim("DISPATCHED", null));

        assertThatThrownBy(() -> validJob().claim(JOB, "run-1", 1)).isInstanceOf(JobNotReadyException.class);
    }

    @Test
    void aCompletedJobOfTheSameRunIsNotServable() throws Exception {
        claims.willRead(claim("COMPLETED", "run-1"));

        assertThatThrownBy(() -> validJob().claim(JOB, "run-1", 1)).isInstanceOf(JobNotServableException.class);
    }

    private static final class FakeClaims implements GradingJobClaims {
        private boolean winNext;
        private final java.util.ArrayDeque<Optional<JobClaim>> queue = new java.util.ArrayDeque<>();
        private final List<String> calls = new ArrayList<>();
        private final List<Integer> budgets = new ArrayList<>();
        private int reads;

        @Override
        public <T> T inTransaction(final Supplier<T> work) {
            return work.get();
        }

        @SafeVarargs
        private void willRead(final Optional<JobClaim>... values) {
            queue.clear();
            queue.addAll(List.of(values));
        }

        @Override
        public boolean claimDispatched(final long jobId, final String runId, final int runAttempt,
                                       final Instant claimedAt, final Integer runBudgetSec) {
            calls.add(jobId + "/" + runId + "/" + runAttempt + "/" + claimedAt);
            budgets.add(runBudgetSec);
            return winNext;
        }

        @Override
        public Optional<JobClaim> currentClaim(final long jobId) {
            reads++;
            if (queue.size() > 1) {
                return queue.poll();
            }
            return queue.isEmpty() ? Optional.empty() : queue.peek();
        }
    }
}
