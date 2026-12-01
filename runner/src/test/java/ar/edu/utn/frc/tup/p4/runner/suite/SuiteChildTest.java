package ar.edu.utn.frc.tup.p4.runner.suite;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SuiteChildTest {

    private static final String HEX = "00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff";

    private static ByteArrayInputStream stdin(String text) {
        return new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void theKeyIsDecodedFromExactlyOneHexLineAndNothingElseIsConsumed() throws IOException {
        ByteArrayInputStream in = stdin(HEX + "\nrest");

        byte[] key = SuiteChild.readKey(in);

        assertThat(key).hasSize(SuiteEvents.KEY_BYTES).startsWith(0x00, 0x11, 0x22).endsWith(0xdd, 0xee, 0xff);
        assertThat(in.readAllBytes()).as("not a byte more than the 65 of the line").isEqualTo("rest".getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void aMissingShortOrUnterminatedKeyIsRefused() {
        for (String bad : new String[] {"", HEX.substring(1) + "\n", HEX, HEX + "x", "\n" + HEX.substring(1),
            "zz" + HEX.substring(2) + "\n"}) {
            assertThatThrownBy(() -> SuiteChild.readKey(stdin(bad))).as(bad).isInstanceOf(RuntimeException.class);
        }
    }

    /** A pipe that hands out at most {@code chunk} bytes per read, like a real descriptor does, then EOF. */
    private static InputStream inChunks(String text, int chunk) {
        ByteArrayInputStream whole = stdin(text);
        return new InputStream() {
            @Override
            public int read() {
                return whole.read();
            }

            @Override
            public int read(byte[] target, int offset, int length) {
                return whole.read(target, offset, Math.min(length, chunk));
            }
        };
    }

    @Test
    void theKeyIsAssembledFromSeveralShortReads() throws IOException {
        for (int chunk = 1; chunk <= 3; chunk++) {
            byte[] key = SuiteChild.readKey(inChunks(HEX + "\n", chunk));

            assertThat(key).as("chunk of " + chunk).hasSize(SuiteEvents.KEY_BYTES).startsWith(0x00, 0x11, 0x22)
                    .endsWith(0xdd, 0xee, 0xff);
        }
    }

    @Test
    void anEndOfFileBeforeTheLastByteIsRefusedWhateverTheSizeOfTheReads() {
        String early = HEX + "\n";
        for (int chunk = 1; chunk <= 3; chunk++) {
            int size = chunk;
            assertThatThrownBy(() -> SuiteChild.readKey(inChunks(early.substring(0, early.length() - 1), size)))
                    .as("chunk of " + chunk).isInstanceOf(IllegalArgumentException.class);
        }
    }
}
