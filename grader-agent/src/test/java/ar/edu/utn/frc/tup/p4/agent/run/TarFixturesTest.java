package ar.edu.utn.frc.tup.p4.agent.run;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

/**
 * The patchers must corrupt the header of the file entry itself. commons-compress may write a PAX extended header
 * first, and a patch that lands there leaves the entry intact, so the rejection tests would prove nothing.
 */
class TarFixturesTest {

    private static final int BLOCK = 512;
    private static final String NAME = "root/src/Exercise/Back.cs";

    @Test
    void withBackslashReplacesTheFirstSlashOfTheFileEntryName() {
        byte[] tar = TarFixtures.withBackslash(new TarFixtures.Builder().file(NAME, "x").build());

        assertThat(fileEntryName(tar)).isEqualTo("root\\src/Exercise/Back.cs");
    }

    @Test
    void withLastBackslashReplacesTheLastSlashOfTheFileEntryName() {
        byte[] tar = TarFixtures.withLastBackslash(new TarFixtures.Builder().file(NAME, "x").build());

        assertThat(fileEntryName(tar)).isEqualTo("root/src/Exercise\\Back.cs");
    }

    @Test
    void withNegativeSizeSetsTheSizeOfTheFileEntryToMinusOne() {
        byte[] tar = TarFixtures.withNegativeSize(new TarFixtures.Builder().file(NAME, "x").build());

        int header = fileEntryHeader(tar);
        byte[] size = Arrays.copyOfRange(tar, header + 124, header + 136);
        byte[] minusOne = new byte[12];
        Arrays.fill(minusOne, (byte) 0xFF);
        assertThat(size).isEqualTo(minusOne);
    }

    /** Offset of the first regular-file header, found by its type flag and ustar magic. */
    private static int fileEntryHeader(byte[] tar) {
        for (int offset = 0; offset + BLOCK <= tar.length; offset += BLOCK) {
            boolean ustar = new String(tar, offset + 257, 5, StandardCharsets.US_ASCII).equals("ustar");
            if (ustar && tar[offset + 156] == '0') {
                return offset;
            }
        }
        throw new AssertionError("the tar has no regular-file header");
    }

    private static String fileEntryName(byte[] tar) {
        int header = fileEntryHeader(tar);
        int end = header;
        while (end < header + 100 && tar[end] != 0) {
            end++;
        }
        return new String(tar, header, end - header, StandardCharsets.US_ASCII);
    }
}
