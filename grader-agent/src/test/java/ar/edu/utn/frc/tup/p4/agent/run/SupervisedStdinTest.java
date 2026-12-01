package ar.edu.utn.frc.tup.p4.agent.run;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

/**
 * The input of the supervisor: nonce, script length, script and bundle, in that order. The runner script of every
 * runtime is checked in SupervisedRuntimeConformanceTest.
 */
class SupervisedStdinTest {

    @Test
    void framesTheNonceTheLengthTheScriptAndTheBundle() {
        byte[] script = "#!/bin/bash\n".getBytes(StandardCharsets.US_ASCII);
        byte[] bundle = {1, 2, 3};

        byte[] stdin = SupervisedStdin.encode("abc", script, bundle);

        String head = "abc\n12\n#!/bin/bash\n";
        assertThat(new String(stdin, 0, head.length(), StandardCharsets.US_ASCII)).isEqualTo(head);
        assertThat(Arrays.copyOfRange(stdin, head.length(), stdin.length)).containsExactly(1, 2, 3);
    }

    @Test
    void theNonceIsRandomAndHex() {
        assertThat(SupervisedStdin.newNonce()).matches("[0-9a-f]{32}").isNotEqualTo(SupervisedStdin.newNonce());
    }
}
