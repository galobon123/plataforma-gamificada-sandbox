package ar.edu.utn.frc.tup.p4.grading.adapter.github;

import ar.edu.utn.frc.tup.p4.executions.domain.RepoRef;
import ar.edu.utn.frc.tup.p4.grading.domain.port.PermanentDownloadException;
import ar.edu.utn.frc.tup.p4.grading.domain.port.TransientDownloadException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Behavior of the fake GitHub client used to test the coordinator. */
class FakeGitHubContentsClientTest {

    private static final String SHA = "3f9a1c2e3f9a1c2e3f9a1c2e3f9a1c2e3f9a1c2e";

    private final FakeGitHubContentsClient client = new FakeGitHubContentsClient();

    private static RepoRef ref(final String repo) {
        return new RepoRef(repo, SHA);
    }

    @Test
    void successReturnsDeterministicBytesAndCountsEachDownload() {
        final byte[] tarball = client.fetchTarball(ref("tpi-org/alumno-123-ej4"));
        final byte[] again = client.fetchTarball(ref("tpi-org/alumno-123-ej4"));

        assertArrayEquals(tarball, again);
        assertEquals(2, client.downloadsPerformed());
    }

    @Test
    void fetchingTheSameRefTwiceCountsAsTwoDownloads() {
        client.fetchTarball(ref("tpi-org/alumno-123-ej4"));
        client.fetchTarball(ref("tpi-org/alumno-123-ej4"));

        assertEquals(2, client.downloadsPerformed());
    }

    @Test
    void differentRefsDownloadDifferentTarballs() {
        client.fetchTarball(ref("tpi-org/alumno-123-ej4"));
        client.fetchTarball(ref("tpi-org/private-tests"));

        assertEquals(2, client.downloadsPerformed());
    }

    @Test
    void mutatingTheReturnedArrayDoesNotCorruptCachedContent() {
        final byte[] first = client.fetchTarball(ref("tpi-org/alumno-123-ej4"));
        first[0] = 'X';

        final byte[] second = client.fetchTarball(ref("tpi-org/alumno-123-ej4"));

        assertNotEquals('X', second[0]);
        assertEquals("fake-tarball:tpi-org/alumno-123-ej4@" + SHA,
                new String(second, StandardCharsets.UTF_8));
    }

    @Test
    void transientModeFailsWithoutDownloadingAndTheRetryDownloads() {
        client.setMode(FakeGitHubContentsClient.Mode.TRANSIENT_FAILURE);

        assertThrows(TransientDownloadException.class,
                () -> client.fetchTarball(ref("tpi-org/alumno-123-ej4")));
        assertEquals(0, client.downloadsPerformed());

        client.setMode(FakeGitHubContentsClient.Mode.SUCCESS);
        client.fetchTarball(ref("tpi-org/alumno-123-ej4"));
        assertEquals(1, client.downloadsPerformed());
    }

    @Test
    void retryAfterModeFailsWithTheHttpStatusAndTheSuggestedWait() {
        client.setMode(FakeGitHubContentsClient.Mode.RETRY_AFTER);

        final TransientDownloadException e = assertThrows(TransientDownloadException.class,
                () -> client.fetchTarball(ref("tpi-org/alumno-123-ej4")));

        assertEquals(429, e.getHttpStatusCode());
        assertEquals(5L, e.getRetryAfterSeconds());
        assertEquals(0, client.downloadsPerformed());
    }

    @Test
    void permanentModeFailsWithoutDownloading() {
        client.setMode(FakeGitHubContentsClient.Mode.PERMANENT_FAILURE);

        assertThrows(PermanentDownloadException.class,
                () -> client.fetchTarball(ref("tpi-org/alumno-123-ej4")));
        assertEquals(0, client.downloadsPerformed());
    }
}