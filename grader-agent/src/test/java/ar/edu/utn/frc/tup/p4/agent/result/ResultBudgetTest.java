package ar.edu.utn.frc.tup.p4.agent.result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** What scores is never cut: it fits whole, or the job is INFRA_ERROR (D10). */
class ResultBudgetTest {

    private static final long CAP = 4096;

    private static int size(AgentResult result) {
        return AgentResultJson.render(result).length;
    }

    private static AgentResult small(Evidence evidence) {
        return AgentResult.completed(new NormalizedResult(new Compilation(CompilationState.OK), List.of(), List.of()),
                evidence);
    }

    @Test
    void aBudgetBelowTheFloorLessTheEnvelopeIsRefused() {
        AgentResult result = small(new Evidence("out", "err", false));
        long tooSmall = ResultBudget.MIN_RESULT_BYTES - ResultBudget.MAX_ENVELOPE_BYTES - 1;

        assertThatThrownBy(() -> ResultBudget.fit(result, tooSmall)).isInstanceOf(IllegalArgumentException.class);
        assertThat(ResultBudget.fit(result, tooSmall + 1)).isSameAs(result);
    }

    @Test
    void aResultUnderTheCapIsReturnedUnchanged() {
        AgentResult result = small(new Evidence("out", "err", false));

        assertThat(ResultBudget.fit(result, CAP)).isSameAs(result);
    }

    @Test
    void aResultExactlyAtTheCapIsKeptAndOneByteLessTrimsIt() {
        AgentResult result = small(new Evidence("x".repeat(5000), "", false));
        long exact = size(result);

        assertThat(ResultBudget.fit(result, exact)).isSameAs(result);
        AgentResult trimmed = ResultBudget.fit(result, exact - 1);
        assertThat(trimmed.evidence().truncated()).isTrue();
        assertThat(trimmed.evidence().stdout()).hasSizeLessThan(5000);
        assertThat(size(trimmed)).isLessThanOrEqualTo((int) (exact - 1));
    }

    @Test
    void oneByteLessCutsStderrToo() {
        AgentResult result = small(new Evidence("", "x".repeat(5000), false));
        long exact = size(result);

        AgentResult trimmed = ResultBudget.fit(result, exact - 1);

        assertThat(trimmed.evidence().stderr()).hasSizeLessThan(5000);
        assertThat(trimmed.evidence().truncated()).isTrue();
        assertThat(size(trimmed)).isLessThanOrEqualTo((int) (exact - 1));
    }

    @Test
    void resultTooLargeWithoutEvidenceStillCarriesEvidence() {
        List<NormalizedTest> tests = new ArrayList<>();
        for (int i = 0; i < 200; i++) {
            tests.add(new NormalizedTest("s", new TestRef("very.long.package.name.SomeTest", "method" + i), List.of(),
                    TestStatus.PASSED));
        }
        AgentResult huge = AgentResult.completed(
                new NormalizedResult(new Compilation(CompilationState.OK), List.of(), tests), null);

        AgentResult fitted = ResultBudget.fit(huge, CAP);

        assertThat(fitted.cause().code()).isEqualTo(CauseCode.RESULT_TOO_LARGE);
        assertThat(fitted.evidence()).isNotNull();
        assertThat(size(fitted)).isLessThanOrEqualTo((int) CAP);
    }

    @Test
    void stdoutIsTrimmedFirstKeepingItsEnd() {
        String stdout = "HEAD" + "x".repeat(10_000) + "TAIL";
        AgentResult trimmed = ResultBudget.fit(small(new Evidence(stdout, "keep me", false)), CAP);

        assertThat(trimmed.status()).isEqualTo(JobStatus.COMPLETED);
        assertThat(trimmed.evidence().stdout()).endsWith("TAIL").doesNotContain("HEAD");
        assertThat(trimmed.evidence().stderr()).isEqualTo("keep me");
        assertThat(trimmed.evidence().truncated()).isTrue();
        assertThat(size(trimmed)).isLessThanOrEqualTo((int) CAP);
    }

    @Test
    void stderrIsTrimmedOnlyAfterStdoutIsEmpty() {
        AgentResult trimmed = ResultBudget.fit(
                small(new Evidence("o".repeat(10_000), "e".repeat(10_000) + "END", false)), CAP);

        assertThat(trimmed.evidence().stdout()).isEmpty();
        assertThat(trimmed.evidence().stderr()).endsWith("END");
        assertThat(size(trimmed)).isLessThanOrEqualTo((int) CAP);
    }

    @Test
    void multibyteCharactersAreNeverSplit() {
        AgentResult trimmed = ResultBudget.fit(small(new Evidence("日".repeat(5000), "", false)), CAP);

        assertThat(trimmed.evidence().stdout()).matches("日*");
        assertThat(size(trimmed)).isLessThanOrEqualTo((int) CAP);
    }

    @Test
    void surrogatePairsAreNeverSplit() {
        AgentResult trimmed = ResultBudget.fit(small(new Evidence("😀".repeat(3000), "", false)), CAP);

        assertThat(trimmed.evidence().stdout().codePoints()).allMatch(codePoint -> codePoint == 0x1F600);
        assertThat(size(trimmed)).isLessThanOrEqualTo((int) CAP);
    }

    @Test
    void escapedCharactersAreMeasuredSerialized() {
        AgentResult trimmed = ResultBudget.fit(small(new Evidence("\u0000".repeat(3000), "", false)), CAP);

        assertThat(size(trimmed)).isLessThanOrEqualTo((int) CAP);
    }

    @Test
    void scoringDataTooLargeIsResultTooLargeAndFits() {
        List<NormalizedTest> tests = new ArrayList<>();
        for (int i = 0; i < 200; i++) {
            tests.add(new NormalizedTest("s", new TestRef("very.long.package.name.SomeTest", "method" + i), List.of(),
                    TestStatus.PASSED));
        }
        AgentResult huge = AgentResult.completed(
                new NormalizedResult(new Compilation(CompilationState.OK), List.of(), tests),
                new Evidence("out".repeat(2000), "err", false));

        AgentResult fitted = ResultBudget.fit(huge, CAP);

        assertThat(fitted.status()).isEqualTo(JobStatus.INFRA_ERROR);
        assertThat(fitted.cause().code()).isEqualTo(CauseCode.RESULT_TOO_LARGE);
        assertThat(fitted.scoring()).isNull();
        assertThat(fitted.evidence()).isNotNull();
        assertThat(size(fitted)).isLessThanOrEqualTo((int) CAP);
    }

    @Test
    void theLimitRangeIsInclusive() {
        assertThat(ResultBudget.isValidLimit(4095)).isFalse();
        assertThat(ResultBudget.isValidLimit(4096)).isTrue();
        assertThat(ResultBudget.isValidLimit(2_097_152)).isTrue();
        assertThat(ResultBudget.isValidLimit(2_097_153)).isFalse();
        assertThat(ResultBudget.isValidLimit(Long.MAX_VALUE)).isFalse();
        assertThat(ResultBudget.isValidLimit(Long.MIN_VALUE)).isFalse();
    }

    @Test
    void anInvalidLimitIsInvalidResultLimitWithoutEvidence() {
        AgentResult result = ResultBudget.invalidLimit(Long.MAX_VALUE);

        assertThat(result.status()).isEqualTo(JobStatus.INFRA_ERROR);
        assertThat(result.cause().code()).isEqualTo(CauseCode.INVALID_RESULT_LIMIT);
        assertThat(result.cause().detail()).contains("9223372036854775807", "[4096, 2097152]");
        assertThat(result.evidence()).isNull();
        assertThat(size(result)).isLessThanOrEqualTo(ResultBudget.MAX_BARE_ERROR_BYTES);
    }

    @Test
    void aTimeoutWithHugeEvidenceIsTrimmedAndKeepsItsStatus() {
        AgentResult fitted = ResultBudget.fit(AgentResult.timeout(new Evidence("x".repeat(10_000), "", false)), CAP);

        assertThat(fitted.status()).isEqualTo(JobStatus.TIMEOUT);
        assertThat(size(fitted)).isLessThanOrEqualTo((int) CAP);
    }

    @Test
    void aStreamTenTimesTheCapIsCutKeepingItsEnd() {
        String stdout = "HEAD" + "x".repeat((int) CAP * 10) + "TAIL";
        AgentResult trimmed = ResultBudget.fit(small(new Evidence(stdout, "", false)), CAP);

        assertThat(trimmed.evidence().stdout()).endsWith("TAIL").doesNotContain("HEAD");
        assertThat(trimmed.evidence().truncated()).isTrue();
        assertThat(size(trimmed)).isLessThanOrEqualTo((int) CAP);
    }

    @Test
    void aStreamThatFitsKeepsTruncatedFalse() {
        AgentResult trimmed = ResultBudget.fit(small(new Evidence("x".repeat(100), "y".repeat(100), false)), CAP);

        assertThat(trimmed.evidence().truncated()).isFalse();
        assertThat(trimmed.evidence().stdout()).hasSize(100);
    }

    @Test
    void aHugeStreamAmongSmallOnesStillFits() {
        AgentResult trimmed = ResultBudget.fit(
                small(new Evidence("o".repeat(20_000_000) + "END", "small", false)), CAP);

        assertThat(trimmed.evidence().stdout()).endsWith("END");
        assertThat(trimmed.evidence().stderr()).isEqualTo("small");
        assertThat(trimmed.evidence().truncated()).isTrue();
        assertThat(size(trimmed)).isLessThanOrEqualTo((int) CAP);
    }

    @Test
    void lastCodePointsKeepsTheEndWithoutSplittingPairs() {
        String smile = "\uD83D\uDE00";
        assertThat(ResultBudget.lastCodePoints("abcdef", 3)).isEqualTo("def");
        assertThat(ResultBudget.lastCodePoints("ab", 3)).isEqualTo("ab");
        assertThat(ResultBudget.lastCodePoints(smile.repeat(5), 3)).isEqualTo(smile.repeat(3));
        assertThat(ResultBudget.lastCodePoints("a" + smile.repeat(2), 3)).isEqualTo("a" + smile.repeat(2));
        assertThat(ResultBudget.lastCodePoints("abc", Long.MAX_VALUE)).isEqualTo("abc");
    }
}
