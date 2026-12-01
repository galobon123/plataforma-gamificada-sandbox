package ar.edu.utn.frc.tup.p4.grading.domain.port;

import ar.edu.utn.frc.tup.p4.executions.domain.RepoRef;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

/** Pins the signature of the port; behavior is covered by the adapters. */
class GitHubContentsClientShapeTest {

    private static final String SHA = "3f9a1c2e3f9a1c2e3f9a1c2e3f9a1c2e3f9a1c2e";

    private final GitHubContentsClient client = new StubClient();

    @Test
    void fetchTarballTakesARepoRefAndReturnsTheTarballBytes() {
        final RepoRef ref = new RepoRef("tpi-org/alumno-123-ej4", SHA);

        assertArrayEquals(new byte[] {1}, client.fetchTarball(ref));
    }

    private static final class StubClient implements GitHubContentsClient {

        @Override
        public byte[] fetchTarball(final RepoRef ref) {
            return new byte[] {1};
        }
    }
}
