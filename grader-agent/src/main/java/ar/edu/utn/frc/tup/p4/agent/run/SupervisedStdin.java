package ar.edu.utn.frc.tup.p4.agent.run;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.HexFormat;

/**
 * The stdin protocol of the layer 1 supervisor: the nonce on the first line, the length of the runner script on the
 * second, the script itself and, to the end of the input, the tar of the bundle. The nonce frames the envelope the
 * supervisor writes back, so the code of the student, which never sees stdin, cannot forge one.
 */
public final class SupervisedStdin {

    /** Room for the two line ends and the digits of the length. */
    private static final int FRAMING_BYTES = 16;
    /** Random bytes of the nonce. */
    private static final int NONCE_BYTES = 16;
    /** Source of the nonces. */
    private static final SecureRandom RANDOM = new SecureRandom();

    private SupervisedStdin() {
    }

    /**
     * A fresh nonce.
     *
     * @return 32 lowercase hex characters
     */
    public static String newNonce() {
        byte[] bytes = new byte[NONCE_BYTES];
        RANDOM.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }

    /**
     * The trusted runner script of a supervised image; the image does not bake it in.
     *
     * @param kind the runtime of the image
     * @return the bytes of the script
     * @throws RunException if the agent was built without it
     */
    public static byte[] runner(SupervisedJob.RuntimeKind kind) throws RunException {
        try (InputStream script = SupervisedStdin.class.getResourceAsStream(kind.runnerScript())) {
            if (script == null) {
                throw new RunException("the runner script of the " + kind.label() + " image is missing from the agent");
            }
            return script.readAllBytes();
        } catch (IOException e) {
            throw new RunException("the runner script of the " + kind.label() + " image could not be read", e);
        }
    }

    /**
     * Frames the input of the supervisor.
     *
     * @param nonce  the secret that frames the envelope
     * @param script the runner script, not empty
     * @param bundle the tar of the bundle
     * @return the bytes to send on stdin
     */
    public static byte[] encode(String nonce, byte[] script, byte[] bundle) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(script.length + bundle.length + nonce.length() + FRAMING_BYTES);
        out.writeBytes((nonce + "\n" + script.length + "\n").getBytes(StandardCharsets.US_ASCII));
        out.writeBytes(script);
        out.writeBytes(bundle);
        return out.toByteArray();
    }
}
