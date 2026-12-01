package ar.edu.utn.frc.tup.p4.runner.suite;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;

@SuppressWarnings("PMD.CommentSize")
class SuiteEventsTest {

    private static final long MAX_BYTES = 1024 * 1024;
    private static final int MAX_LINES = 100;
    private static final SuiteEvents.Event DISCOVERED = new SuiteEvents.Discovered("my.Class", "myMethod");
    private static final SuiteEvents.Event RESULT =
            new SuiteEvents.Result("my.Class", "myMethod", List.of("tag1", "tag2"), "PASSED");
    private static final SuiteEvents.Event FINISHED = new SuiteEvents.Finished();

    private final byte[] key = SuiteEvents.newKey();

    private byte[] signed(byte[] withKey, SuiteEvents.Event... events) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        SuiteEvents.Writer writer = new SuiteEvents.Writer(out, withKey);
        for (SuiteEvents.Event event : events) {
            writer.write(event);
        }
        return out.toByteArray();
    }

    private SuiteEvents.Verified verify(byte[] stream) {
        return SuiteEvents.readVerified(new ByteArrayInputStream(stream), key, MAX_BYTES, MAX_LINES);
    }

    /** The events when the whole stream is accepted, empty otherwise (rejected or truncated). */
    private Optional<List<SuiteEvents.Event>> read(byte[] stream) {
        return accepted(verify(stream));
    }

    private static Optional<List<SuiteEvents.Event>> accepted(SuiteEvents.Verified verified) {
        return verified.rejection() == SuiteEvents.Rejection.NONE ? Optional.of(verified.events()) : Optional.empty();
    }

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] join(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] part : parts) {
            out.writeBytes(part);
        }
        return out.toByteArray();
    }

    @Test
    void writeAndReadRoundTrip() throws IOException {
        List<SuiteEvents.Event> events = read(signed(key, DISCOVERED, RESULT, FINISHED)).orElseThrow();

        assertEquals(3, events.size());
        assertEquals(DISCOVERED, events.get(0));
        assertEquals(RESULT, events.get(1));
        assertEquals(FINISHED, events.get(2));
    }

    @Test
    void aLineSignedWithAnotherKeyRejectsTheWholeRun() throws IOException {
        assertTrue(read(signed(SuiteEvents.newKey(), DISCOVERED, RESULT, FINISHED)).isEmpty());
        assertTrue(read(join(signed(key, DISCOVERED), signed(SuiteEvents.newKey(), FINISHED))).isEmpty());
    }

    @Test
    void anUnsignedLineRejectsTheWholeRun() throws IOException {
        byte[] unsigned = "{\"event\":\"finished\"}\n".getBytes(StandardCharsets.UTF_8);

        assertTrue(read(unsigned).isEmpty());
        assertTrue(read(join(signed(key, DISCOVERED), unsigned)).isEmpty());
    }

    @Test
    void aTamperedPayloadIsRejected() throws IOException {
        String line = new String(signed(key, RESULT), StandardCharsets.UTF_8).replace("PASSED", "FAILED");

        assertTrue(read(line.getBytes(StandardCharsets.UTF_8)).isEmpty());
    }

    @Test
    void aRepeatedLineIsRejectedEvenThoughItsTagIsValid() throws IOException {
        byte[] first = signed(key, DISCOVERED);

        assertTrue(read(join(first, first, signed(key, FINISHED))).isEmpty());
    }

    @Test
    void aLineOutOfOrderIsRejected() throws IOException {
        // Same key, same writer, but the second line is delivered before the first one.
        ByteArrayOutputStream first = new ByteArrayOutputStream();
        ByteArrayOutputStream second = new ByteArrayOutputStream();
        SuiteEvents.Writer writer = new SuiteEvents.Writer(first, key);
        writer.write(DISCOVERED);
        SuiteEvents.Writer sameKey = new SuiteEvents.Writer(second, key);
        sameKey.write(DISCOVERED);
        sameKey.write(FINISHED);
        byte[] secondLineOnly = new String(second.toByteArray(), StandardCharsets.UTF_8)
                .lines().skip(1).findFirst().orElseThrow().concat("\n").getBytes(StandardCharsets.UTF_8);

        assertTrue(read(join(secondLineOnly, first.toByteArray())).isEmpty());
    }

    @Test
    void aSkippedLineIsRejected() throws IOException {
        byte[] all = signed(key, DISCOVERED, RESULT, FINISHED);
        String[] lines = new String(all, StandardCharsets.UTF_8).split("\n");
        byte[] withoutTheMiddleOne = (lines[0] + "\n" + lines[2] + "\n").getBytes(StandardCharsets.UTF_8);

        assertTrue(read(withoutTheMiddleOne).isEmpty());
    }

    @Test
    void aStreamThatEndsInTheMiddleOfALineIsRejected() throws IOException {
        byte[] all = signed(key, DISCOVERED, FINISHED);
        byte[] truncated = java.util.Arrays.copyOf(all, all.length - 5);

        assertTrue(read(truncated).isEmpty());
    }

    @Test
    void blankLinesAndGarbageAreRejected() throws IOException {
        assertTrue(read("\n".getBytes(StandardCharsets.UTF_8)).isEmpty());
        assertTrue(read(join(signed(key, DISCOVERED), "\n".getBytes(StandardCharsets.UTF_8))).isEmpty());
        assertTrue(read("\u001b[31mnot a protocol\n".getBytes(StandardCharsets.UTF_8)).isEmpty());
    }

    @Test
    void theLimitsOfSizeAndLinesAreEnforcedAndTheStreamIsStillDrained() throws IOException {
        byte[] many = new byte[0];
        for (int i = 0; i < 3; i++) {
            many = join(many, signed(key, DISCOVERED));
        }
        // A writer per line would restart the sequence, so the second block is out of sequence as well: the limit is
        // what matters here, so use one writer only.
        byte[] oneWriter = signed(key, DISCOVERED, DISCOVERED, DISCOVERED);

        assertTrue(accepted(SuiteEvents.readVerified(new ByteArrayInputStream(oneWriter), key, MAX_BYTES, 2)).isEmpty());
        assertTrue(accepted(SuiteEvents.readVerified(new ByteArrayInputStream(oneWriter), key, 10, MAX_LINES)).isEmpty());
        assertTrue(accepted(SuiteEvents.readVerified(new ByteArrayInputStream(oneWriter), key, MAX_BYTES, 3)).isPresent());
        assertTrue(many.length > 0);
    }

    @Test
    void aTruncatedTailKeepsTheVerifiedPrefixButIsFlaggedTruncated() throws IOException {
        byte[] all = signed(key, DISCOVERED, RESULT, FINISHED);
        byte[] cut = java.util.Arrays.copyOf(all, all.length - 5);

        SuiteEvents.Verified verified = verify(cut);

        assertEquals(List.of(DISCOVERED, RESULT), verified.events());
        assertEquals(SuiteEvents.Rejection.TRUNCATED, verified.rejection());
        assertTrue(verified.truncated());
    }

    @Test
    void everyCutOfTheLastLineIsATruncationWhateverWhereItFalls() throws IOException {
        byte[] all = signed(key, DISCOVERED, RESULT);
        int firstEnd = new String(all, StandardCharsets.UTF_8).indexOf('\n') + 1;
        byte[] prefix = java.util.Arrays.copyOf(all, firstEnd);
        byte[] last = java.util.Arrays.copyOfRange(all, firstEnd, all.length);
        // From one byte of the line up to the whole line missing only its terminator: all of them can be an honest kill.
        for (int kept = 1; kept < last.length; kept++) {
            SuiteEvents.Verified verified = verify(join(prefix, java.util.Arrays.copyOf(last, kept)));

            assertEquals(SuiteEvents.Rejection.TRUNCATED, verified.rejection(), "kept " + kept);
            assertEquals(List.of(DISCOVERED), verified.events(), "kept " + kept);
        }
    }

    @Test
    void everyCutOfEveryLineAWriterProducedIsATruncationAndNeverNoise() throws IOException {
        // Generated from Writer output, 25 lines so the sequence numbers go from one to two digits: a change of the line
        // format in the Writer that the cut detection does not follow fails here.
        SuiteEvents.Event[] events = new SuiteEvents.Event[25];
        java.util.Arrays.fill(events, DISCOVERED);
        String[] lines = new String(signed(key, events), StandardCharsets.UTF_8).split("\n");
        StringBuilder prefix = new StringBuilder();
        for (int index = 0; index < lines.length; index++) {
            String line = lines[index];
            for (int kept = 1; kept < line.length(); kept++) {
                SuiteEvents.Verified verified = verify(bytes(prefix + line.substring(0, kept)));

                assertEquals(SuiteEvents.Rejection.TRUNCATED, verified.rejection(), "line " + index + " cut at " + kept);
                assertEquals(index, verified.events().size(), "line " + index + " cut at " + kept);
            }
            prefix.append(line).append('\n');
        }
    }

    @Test
    void anUnterminatedTailThatCannotBeACutLineInvalidatesTheWholeRun() throws IOException {
        byte[] all = signed(key, DISCOVERED, RESULT);
        int firstEnd = new String(all, StandardCharsets.UTF_8).indexOf('\n') + 1;
        byte[] prefix = java.util.Arrays.copyOf(all, firstEnd);
        String line = new String(all, firstEnd, all.length - firstEnd, StandardCharsets.UTF_8).stripTrailing();
        String[] noise = {
            "garbage without a terminator",
            "{\"event\":\"finished\"}",
            "x" + line,
            line.substring(0, 64) + ";" + line.substring(65),
            line.substring(0, 65) + "7" + line.substring(66),
            line.toUpperCase(java.util.Locale.ROOT)
        };

        for (String tail : noise) {
            SuiteEvents.Verified verified = verify(join(prefix, bytes(tail)));

            assertEquals(SuiteEvents.Rejection.TRAILING_NOISE, verified.rejection(), tail);
            assertTrue(verified.events().isEmpty(), "noise on the descriptor invalidates the run: " + tail);
            assertTrue(!verified.truncated(), tail);
        }
    }

    @Test
    void aBadLineAfterAValidPrefixStillDiscardsEverything() throws IOException {
        byte[] forged = join(signed(key, DISCOVERED), bytes("{\"event\":\"finished\"}\n"));

        SuiteEvents.Verified verified = verify(forged);

        assertTrue(verified.events().isEmpty());
        assertEquals(SuiteEvents.Rejection.UNSIGNED, verified.rejection());
        assertTrue(!verified.truncated());
    }

    @Test
    void aTruncatedTailAfterABadLineDiscardsEverything() throws IOException {
        byte[] bad = join(signed(SuiteEvents.newKey(), DISCOVERED), signed(key, DISCOVERED, FINISHED));

        SuiteEvents.Verified verified = verify(java.util.Arrays.copyOf(bad, bad.length - 3));

        assertTrue(verified.events().isEmpty());
        assertEquals(SuiteEvents.Rejection.BAD_SIGNATURE, verified.rejection());
    }

    @Test
    void theRejectionReasonTellsWhyTheStreamWasRejected() throws IOException {
        byte[] all = signed(key, DISCOVERED, RESULT, FINISHED);
        String[] lines = new String(all, StandardCharsets.UTF_8).split("\n");
        byte[] skipped = bytes(lines[0] + "\n" + lines[2] + "\n");
        byte[] tampered = bytes(new String(signed(key, RESULT), StandardCharsets.UTF_8).replace("PASSED", "FAILED"));

        assertEquals(SuiteEvents.Rejection.UNSIGNED, verify(bytes("noise from a native library\n")).rejection());
        assertEquals(SuiteEvents.Rejection.UNSIGNED, verify(bytes("\n")).rejection());
        assertEquals(SuiteEvents.Rejection.BAD_SIGNATURE, verify(tampered).rejection());
        assertEquals(SuiteEvents.Rejection.BAD_SIGNATURE, verify(signed(SuiteEvents.newKey(), DISCOVERED)).rejection());
        assertEquals(SuiteEvents.Rejection.OUT_OF_SEQUENCE, verify(skipped).rejection());
        assertEquals(SuiteEvents.Rejection.TRUNCATED, verify(java.util.Arrays.copyOf(all, all.length - 1)).rejection());
        assertEquals(SuiteEvents.Rejection.NONE, verify(all).rejection());
    }

    @Test
    void theRejectionReasonCoversTheLimitsAndAMalformedEvent() throws IOException {
        byte[] oneWriter = signed(key, DISCOVERED, DISCOVERED, DISCOVERED);
        ByteArrayOutputStream malformed = new ByteArrayOutputStream();
        // A signed, in-sequence line whose JSON is not an event.
        byte[] signedNonsense = signedRaw("0:{\"event\":\"nope\"}");
        malformed.writeBytes(signedNonsense);

        assertEquals(SuiteEvents.Rejection.TOO_MANY_LINES,
                SuiteEvents.readVerified(new ByteArrayInputStream(oneWriter), key, MAX_BYTES, 2).rejection());
        assertEquals(SuiteEvents.Rejection.TOO_MANY_BYTES,
                SuiteEvents.readVerified(new ByteArrayInputStream(oneWriter), key, 10, MAX_LINES).rejection());
        assertEquals(SuiteEvents.Rejection.LINE_TOO_LONG,
                verify(new byte[300 * 1024]).rejection());
        assertEquals(SuiteEvents.Rejection.MALFORMED_EVENT, verify(malformed.toByteArray()).rejection());
    }

    private byte[] signedRaw(String payload) throws IOException {
        // Same construction as the Writer, for a payload the Writer would never produce.
        try {
            javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
            mac.init(new javax.crypto.spec.SecretKeySpec(key, "HmacSHA256"));
            String tag = java.util.HexFormat.of().formatHex(mac.doFinal(bytes(payload)));
            return bytes(tag + ":" + payload + "\n");
        } catch (java.security.GeneralSecurityException e) {
            throw new IOException(e);
        }
    }

    /** Delivers the stream in tiny reads, so lines are split across the blocks the reader gets. */
    private static java.io.InputStream dribble(byte[] data, int chunk) {
        return new ByteArrayInputStream(data) {
            @Override
            public synchronized int read(byte[] b, int off, int len) {
                return super.read(b, off, Math.min(len, chunk));
            }
        };
    }

    @Test
    void aLineSplitAcrossReadBlocksIsReassembledIdenticallyToAWholeRead() throws IOException {
        SuiteEvents.Event longResult = new SuiteEvents.Result("my.Class", "myMethod",
                List.of("x".repeat(20_000)), "PASSED");
        byte[] stream = signed(key, DISCOVERED, longResult, FINISHED);

        for (int chunk : new int[] {1, 7, 64, 8191, 8192, 8193}) {
            SuiteEvents.Verified verified = SuiteEvents.readVerified(dribble(stream, chunk), key, MAX_BYTES, MAX_LINES);

            assertEquals(List.of(DISCOVERED, longResult, FINISHED), verified.events(), "chunk " + chunk);
            assertEquals(SuiteEvents.Rejection.NONE, verified.rejection(), "chunk " + chunk);
        }
    }

    @Test
    void theWriterKeepsSigningAfterTheCallerZeroesItsKeyArray() throws IOException {
        byte[] mine = key.clone();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        SuiteEvents.Writer writer = new SuiteEvents.Writer(out, mine);
        java.util.Arrays.fill(mine, (byte) 0);

        writer.write(DISCOVERED);
        writer.write(FINISHED);

        assertEquals(List.of(DISCOVERED, FINISHED), read(out.toByteArray()).orElseThrow());
    }

    @Test
    void throwsOnUnknownKey() {
        assertThrows(Exception.class, () -> SuiteEvents.parseLine("{\"event\":\"discovered\",\"unknown\":\"key\"}"));
    }

    @Test
    void throwsOnInvalidDiscoveredShapes() {
        assertThrows(IllegalArgumentException.class, () -> SuiteEvents.parseLine("{\"event\":\"discovered\",\"method\":\"m\"}"));
        assertThrows(IllegalArgumentException.class, () -> SuiteEvents.parseLine("{\"event\":\"discovered\",\"class\":\"   \",\"method\":\"m\"}"));
        assertThrows(IllegalArgumentException.class, () -> SuiteEvents.parseLine("{\"event\":\"discovered\",\"class\":\"A\"}"));
        assertThrows(IllegalArgumentException.class, () -> SuiteEvents.parseLine("{\"event\":\"discovered\",\"class\":\"A\",\"method\":\"\"}"));
    }

    @Test
    void throwsOnInvalidResultShapes() {
        assertThrows(IllegalArgumentException.class, () -> SuiteEvents.parseLine("{\"event\":\"result\",\"method\":\"m\",\"tags\":[],\"status\":\"PASSED\"}"));
        assertThrows(IllegalArgumentException.class, () -> SuiteEvents.parseLine("{\"event\":\"result\",\"class\":\"\",\"method\":\"m\",\"tags\":[],\"status\":\"PASSED\"}"));
        assertThrows(IllegalArgumentException.class, () -> SuiteEvents.parseLine("{\"event\":\"result\",\"class\":\"A\",\"tags\":[],\"status\":\"PASSED\"}"));
        assertThrows(IllegalArgumentException.class, () -> SuiteEvents.parseLine("{\"event\":\"result\",\"class\":\"A\",\"method\":\"  \",\"tags\":[],\"status\":\"PASSED\"}"));
        assertThrows(IllegalArgumentException.class, () -> SuiteEvents.parseLine("{\"event\":\"result\",\"class\":\"A\",\"method\":\"m\",\"status\":\"PASSED\"}"));
        assertThrows(IllegalArgumentException.class, () -> SuiteEvents.parseLine("{\"event\":\"result\",\"class\":\"A\",\"method\":\"m\",\"tags\":[],\"status\":null}"));
        assertThrows(IllegalArgumentException.class, () -> SuiteEvents.parseLine("{\"event\":\"result\",\"class\":\"A\",\"method\":\"m\",\"tags\":[],\"status\":\"\"}"));
        assertThrows(IllegalArgumentException.class, () -> SuiteEvents.parseLine("{\"event\":\"result\",\"class\":\"A\",\"method\":\"m\",\"tags\":[],\"status\":\"INVALID_STATUS\"}"));
    }
}
