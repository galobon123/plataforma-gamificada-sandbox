package ar.edu.utn.frc.tup.p4.agent.result;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import tools.jackson.core.io.JsonStringEncoder;

/**
 * A cause must always fit: the error is what the agent sends when nothing
 * else fits (D12).
 */
class CauseTest {

    private static final String HOSTILE_DETAIL = "\\\"\u0001ñ日😀".repeat(200);

    private static int escapedSize(String text) {
        return JsonStringEncoder.getInstance().quoteAsUTF8(text).length;
    }

    @Test
    void aShortDetailIsKeptAsIs() {
        assertThat(Cause.of(CauseCode.RUNNER_FAILED, "the runner exited with code 1").detail())
                .isEqualTo("the runner exited with code 1");
    }

    @Test
    void aLongDetailIsCutToTheEscapedByteLimitWithoutSplittingCharacters() {
        String detail = Cause.of(CauseCode.RESULTS_INVALID, HOSTILE_DETAIL).detail();

        assertThat(escapedSize(detail)).isLessThanOrEqualTo(Cause.MAX_DETAIL_BYTES);
        assertThat(HOSTILE_DETAIL).startsWith(detail);
        assertThat(new String(detail.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8)).isEqualTo(detail);
    }

    @Test
    void aLoneHighSurrogateBecomesTheReplacementCharacter() {
        assertThat(Cause.of(CauseCode.RESULTS_INVALID, "a\uD800b").detail()).isEqualTo("a�b");
    }

    @Test
    void aLoneLowSurrogateBecomesTheReplacementCharacter() {
        assertThat(Cause.of(CauseCode.RESULTS_INVALID, "a\uDC00").detail()).isEqualTo("a�");
    }

    @Test
    void aLoneSurrogateAtTheCutPointStillFits() {
        String prefix = "x".repeat(Cause.MAX_DETAIL_BYTES - 1);
        String detail = Cause.of(CauseCode.RESULTS_INVALID, prefix + "\uD800tail").detail();

        assertThat(escapedSize(detail)).isLessThanOrEqualTo(Cause.MAX_DETAIL_BYTES);
        assertThat(detail).startsWith(prefix);
    }

    @Test
    void theLargestPossibleBareErrorFitsIn512Bytes() {
        for (CauseCode code : CauseCode.values()) {
            byte[] json = AgentResultJson.render(AgentResult.infraError(Cause.of(code, HOSTILE_DETAIL), null));

            assertThat(json.length).as(code.wire()).isLessThanOrEqualTo(512);
        }
    }
}
