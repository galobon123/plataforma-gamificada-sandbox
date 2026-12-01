package ar.edu.utn.frc.tup.p4.executions.adapter;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Unit tests for {@link Sha256}: lowercase hex of the SHA-256 digest (issue #355).
 */
class Sha256Test {

    @Test
    void hexOfAbcMatchesTheFips180Vector() {
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
                Sha256.hex("abc".getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void hexOfEmptyInputMatchesTheKnownDigest() {
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
                Sha256.hex(new byte[0]));
    }
}
