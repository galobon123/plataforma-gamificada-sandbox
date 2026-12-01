package ar.edu.utn.frc.tup.p4.agent.run;

import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.transport.DockerHttpClient;
import java.io.IOException;

/**
 * The clients of the daemon; the socket timeout is per client.
 *
 * @param control every call but wait
 * @param waiter  wait only, with a timeout longer than any run
 * @param raw     a transport with a client of its own per call, for the attach
 */
public record DockerEngine(DockerClient control, DockerClient waiter, DockerHttpClient raw)
        implements AutoCloseable {

    /**
     * Closes both clients; each closes the transport it was built over, and
     * {@code raw} holds none between calls, so it is not closed.
     * Both are tried; a second failure is kept as suppressed.
     *
     * @throws IOException if a client could not be closed
     */
    @Override
    public void close() throws IOException {
        IOException failure = closing(control, null);
        failure = closing(waiter, failure);
        if (failure != null) {
            throw failure;
        }
    }

    // The first failure so far, with this one added to it.
    private static IOException closing(DockerClient client, IOException earlier) {
        try {
            client.close();
            return earlier;
        } catch (IOException e) {
            if (earlier == null) {
                return e;
            }
            earlier.addSuppressed(e);
            return earlier;
        }
    }
}
