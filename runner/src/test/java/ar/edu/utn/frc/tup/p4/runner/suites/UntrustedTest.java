package ar.edu.utn.frc.tup.p4.runner.suites;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class UntrustedTest {

    @Test
    void nullIsQuotedAsNullString() {
        assertThat(Untrusted.quote(null)).isEqualTo("null");
    }

    @Test
    void escapesBackslashAndQuote() {
        assertThat(Untrusted.quote("a\\b\"c")).isEqualTo("\"a\\\\b\\\"c\"");
    }

    @Test
    void escapesLineAndParagraphSeparatorsAndControls() {
        assertThat(Untrusted.quote("a\u2028b\u2029c\nd\te")).isEqualTo("\"a\\u2028b\\u2029c\\u000ad\\u0009e\"");
    }

    @Test
    void handlesEmojisCorrectly() {
        assertThat(Untrusted.quote("a \ud83d\ude00 b")).isEqualTo("\"a \ud83d\ude00 b\"");
    }

    @Test
    void aLongValueIsCutOnACodePointAndNeverInTheMiddleOfAPair() {
        String emoji = "😀";
        String value = "a".repeat(79) + emoji + "tail";

        String quoted = Untrusted.quote(value);

        assertThat(quoted).isEqualTo("\"" + "a".repeat(79) + emoji + "...\"");
        assertThat(quoted).doesNotContain("\\ud83d");
    }

    @Test
    void aValueOfExactlyTheLimitIsNotCut() {
        String value = "b".repeat(80);

        assertThat(Untrusted.quote(value)).isEqualTo("\"" + value + "\"");
    }

    @Test
    void escapesNonPrintableAboveBmp() {
        // U+E0000 is a FORMAT character
        String s = new String(new int[]{0xE0000}, 0, 1);
        assertThat(Untrusted.quote(s)).isEqualTo("\"\\u{e0000}\"");
    }

    @Test
    void linesKeepsNewlinesAndTabsAndDropsCarriageReturns() {
        assertThat(Untrusted.lines("a\r\nb\tc", 100)).isEqualTo("a\nb\tc");
    }

    @Test
    void linesEscapesWhatQuoteEscapesButLeavesQuotesAndBackslashesAlone() {
        assertThat(Untrusted.lines("x\u001b[31m\u202ey\u2028z \"q\" \\", 100))
                .isEqualTo("x\\u001b[31m\\u202ey\\u2028z \"q\" \\");
    }

    @Test
    void linesKeepsTheHeadAndMarksTheCut() {
        assertThat(Untrusted.lines("abcdef", 3)).isEqualTo("abc\n... truncated");
        assertThat(Untrusted.lines("abc", 3)).isEqualTo("abc");
    }

    @Test
    void linesNeverGrowsPastTheLimitWhenItEscapes() {
        assertThat(Untrusted.lines("\u001b\u001b", 8)).isEqualTo("\\u001b\n... truncated");
    }
}
