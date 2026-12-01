package ar.edu.utn.frc.tup.p4.grading.usecase;

import ar.edu.utn.frc.tup.p4.grading.domain.JobClaim;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.AgentCapabilities;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.ClaimDecision;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.ManifestVersionRefusedException;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.GradingManifest;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestComponentSpec;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestComposition;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestLimits;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestMaterial;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestSuite;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.RunnerSpec;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingJobClaims;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * D2 negotiation on the claim: a manifest v2 is claimed only by an agent that announced {@code composition-v2} in a
 * deployment that grades compositions; every other case is refused before the job is claimed.
 */
class ClaimGradingJobVersionNegotiationTest {

    private static final long JOB = 42L;

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-05-01T12:00:00Z"), ZoneOffset.UTC);

    private final BuildGradingManifest build = mock(BuildGradingManifest.class);

    private final FakeClaims claims = new FakeClaims();

    private static GradingManifest manifest(final ManifestComposition composition, final String component) {
        return new GradingManifest("42",
                new RunnerSpec("ghcr.io/test/runner@sha256:" + "a".repeat(64),
                        new ManifestLimits(new BigDecimal("2"), 1024, 512, 120, 1_048_576, 10_485_760L)),
                new ManifestMaterial("/grading-jobs/42/source.tar", "/grading-jobs/42/tests.tar", "tests"),
                List.of(new ManifestSuite("api-basic", List.of("t.T"), null, 60, component)),
                "/grading-jobs/42/result", composition, null);
    }

    private static GradingManifest v1() {
        return manifest(null, null);
    }

    private static GradingManifest v2() {
        return manifest(new ManifestComposition(List.of("api-a", "db-support"), List.of("api-a")), "api-a");
    }

    private ClaimGradingJob useCase(final GradingManifest served, final boolean compositionEnabled) {
        when(build.build(JOB)).thenReturn(served);
        return new ClaimGradingJob(build, claims, CLOCK, null, compositionEnabled);
    }

    @Test
    void v2ManifestIsServedToAnAgentThatAnnouncedItWhenCompositionIsEnabled() {
        claims.dispatched = true;

        final GradingManifest served = useCase(v2(), true)
                .claim(JOB, "run-1", 1, null, AgentCapabilities.manifestVersions("composition-v2"));

        assertThat(served.schemaVersion()).isEqualTo(2);
        assertThat(claims.calls).hasSize(1);
    }

    @Test
    void v2ManifestIsRefusedWithoutAnnouncementAndTheJobStaysUnclaimed() {
        claims.dispatched = true;

        assertThatThrownBy(() -> useCase(v2(), true).claim(JOB, "run-1", 1, null, Set.of()))
                .isInstanceOfSatisfying(ManifestVersionRefusedException.class,
                        e -> assertThat(e.decision()).isEqualTo(ClaimDecision.REFUSE_AGENT_UNSUPPORTED));
        assertThat(claims.calls).isEmpty();
    }

    @Test
    void v2ManifestIsRefusedWhenCompositionIsDisabledEvenForACapableAgent() {
        claims.dispatched = true;

        assertThatThrownBy(() -> useCase(v2(), false)
                .claim(JOB, "run-1", 1, null, Set.of(2)))
                .isInstanceOfSatisfying(ManifestVersionRefusedException.class,
                        e -> assertThat(e.decision()).isEqualTo(ClaimDecision.REFUSE_COMPOSITION_DISABLED));
        assertThat(claims.calls).isEmpty();
    }

    @Test
    void v2ManifestIsRefusedOnAReplayFromTheClaimingRunToo() {
        claims.dispatched = false;

        assertThatThrownBy(() -> useCase(v2(), true).claim(JOB, "run-1", 1, null, Set.of()))
                .isInstanceOf(ManifestVersionRefusedException.class);
    }

    @Test
    void v1ManifestIsServedWhateverTheAgentAnnouncedAndTheFlagSays() {
        claims.dispatched = true;

        assertThat(useCase(v1(), false).claim(JOB, "run-1", 1, null, Set.of()).schemaVersion()).isEqualTo(1);
        assertThat(useCase(v1(), true).claim(JOB, "run-1", 1, null).schemaVersion()).isEqualTo(1);
    }

    @Test
    void capabilityHeaderOnlyAnnouncesTheExactToken() {
        assertThat(AgentCapabilities.manifestVersions(null)).isEmpty();
        assertThat(AgentCapabilities.manifestVersions("")).isEmpty();
        assertThat(AgentCapabilities.manifestVersions("composition-v3, other")).containsExactly(3);
        assertThat(AgentCapabilities.manifestVersions("composition-v2x")).isEmpty();
        assertThat(AgentCapabilities.manifestVersions("other, Composition-V2 ")).containsExactly(2);
    }

    @Test
    void capabilityHeaderAccumulatesBothCompositionTokens() {
        assertThat(AgentCapabilities.manifestVersions("composition-v2, composition-v3"))
                .containsExactlyInAnyOrder(2, 3);
    }

    @Test
    void aNewPerComponentFlagDoesNotAffectAV1Manifest() {
        claims.dispatched = true;
        when(build.build(JOB)).thenReturn(v1());

        final ClaimGradingJob useCase = new ClaimGradingJob(build, claims, CLOCK, null, false, true);

        assertThat(useCase.claim(JOB, "run-1", 1, null, Set.of()).schemaVersion()).isEqualTo(1);
        assertThat(claims.budgets).containsOnlyNulls().hasSize(1);
    }

    @Test
    void aV1ManifestIsStillServedWithBothCompositionFlagsOn() {
        claims.dispatched = true;
        when(build.build(JOB)).thenReturn(v1());

        final ClaimGradingJob useCase = new ClaimGradingJob(build, claims, CLOCK, null, true, true);

        assertThat(useCase.claim(JOB, "run-1", 1, null, Set.of()).schemaVersion()).isEqualTo(1);
        assertThat(claims.budgets).containsOnlyNulls().hasSize(1);
    }

    @Test
    void aV2ClaimPassesNoRunBudget() {
        claims.dispatched = true;

        useCase(v2(), true).claim(JOB, "run-1", 1, null, AgentCapabilities.manifestVersions("composition-v2"));

        assertThat(claims.budgets).containsOnlyNulls().hasSize(1);
    }

    @Test
    void aV3ClaimPassesTheSumOfTheSelectedComponentsDeadlinesAsRunBudget() {
        claims.dispatched = true;
        final GradingManifest v3 = new GradingManifest("42", null,
                new ManifestMaterial("/grading-jobs/42/source.tar", "/grading-jobs/42/tests.tar", "tests"),
                List.of(new ManifestSuite("s-a", List.of("t.A"), null, 60, "api-a"),
                        new ManifestSuite("s-b", List.of("t.B"), null, 60, "api-b")),
                "/grading-jobs/42/result", null,
                List.of(selectedComponent("api-a", 60), new ManifestComponentSpec("db-seed"),
                        selectedComponent("api-b", 90)));
        when(build.build(JOB)).thenReturn(v3);

        new ClaimGradingJob(build, claims, CLOCK, null, false, true)
                .claim(JOB, "run-1", 1, null, AgentCapabilities.manifestVersions("composition-v3"));

        // (60 + 30) + (90 + 30)
        assertThat(claims.budgets).containsExactly(210);
    }

    private static ManifestComponentSpec selectedComponent(final String id, final int timeoutSec) {
        return new ManifestComponentSpec(id, "src/" + id, "tests/" + id, List.of(),
                new RunnerSpec("ghcr.io/test/runner@sha256:" + "a".repeat(64),
                        new ManifestLimits(new BigDecimal("2"), 1024, 512, timeoutSec, 1_048_576, 10_485_760L)));
    }

    private static final class FakeClaims implements GradingJobClaims {
        private boolean dispatched;
        private final List<String> calls = new ArrayList<>();
        private final List<Integer> budgets = new ArrayList<>();

        @Override
        public <T> T inTransaction(final Supplier<T> work) {
            return work.get();
        }

        @Override
        public boolean claimDispatched(final long jobId, final String runId, final int runAttempt,
                                       final Instant claimedAt, final Integer runBudgetSec) {
            calls.add(jobId + "/" + runId);
            budgets.add(runBudgetSec);
            return true;
        }

        @Override
        public Optional<JobClaim> currentClaim(final long jobId) {
            return Optional.of(dispatched ? new JobClaim("DISPATCHED", null, "run-1") : new JobClaim("RUNNING", "run-1"));
        }
    }
}
