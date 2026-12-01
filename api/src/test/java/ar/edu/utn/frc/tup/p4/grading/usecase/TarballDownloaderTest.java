package ar.edu.utn.frc.tup.p4.grading.usecase;

import ar.edu.utn.frc.tup.p4.authz.ServiceTokenUnavailableException;
import ar.edu.utn.frc.tup.p4.grading.adapter.github.FakeGitHubContentsClient;
import ar.edu.utn.frc.tup.p4.grading.adapter.github.FakeGitHubContentsClient.Mode;
import ar.edu.utn.frc.tup.p4.executions.domain.RepoRef;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GitHubContentsClient;
import ar.edu.utn.frc.tup.p4.grading.usecase.TarballDownloadDecision.Downloaded;
import ar.edu.utn.frc.tup.p4.grading.usecase.TarballDownloadDecision.Rejected;
import ar.edu.utn.frc.tup.p4.grading.usecase.TarballDownloadDecision.RejectKind;
import ar.edu.utn.frc.tup.p4.grading.usecase.TarballDownloadDecision.Retryable;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Maps the GitHub error table (spec E1): one case per row, with the fake client. */
class TarballDownloaderTest {

    private static final String REPO = "tpi-org/alumno-123-ej4";
    private static final String SHA = "3f9a1c2e3f9a1c2e3f9a1c2e3f9a1c2e3f9a1c2e";

    private final FakeGitHubContentsClient client = new FakeGitHubContentsClient();

    private static RepoRef ref() {
        return new RepoRef(REPO, SHA);
    }

    private TarballDownloadDecision download() {
        return new TarballDownloader(client).download(ref());
    }

    @Test
    void successRowDownloadsTheTarball() {
        final TarballDownloadDecision decision = download();

        assertThat(decision).isInstanceOf(Downloaded.class);
        assertThat(((Downloaded) decision).tarball())
                .isEqualTo(("fake-tarball:" + REPO + "@" + SHA)
                        .getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void aSuccessFetchesTheTarballExactlyOnce() {
        download();

        assertThat(client.downloadsPerformed()).isEqualTo(1);
    }

    @Test
    void transientRowKeepsTheJobPending() {
        client.setMode(Mode.TRANSIENT_FAILURE);

        assertThat(download()).isInstanceOf(Retryable.class);
    }

    @Test
    void aTransientWithRetryAfterKeepsTheJobPendingAndCarriesTheWait() {
        client.setMode(Mode.RETRY_AFTER);

        final TarballDownloadDecision decision = download();

        assertThat(decision).isInstanceOf(Retryable.class);
        assertThat(((Retryable) decision).retryAfterSeconds()).isEqualTo(5L);
    }

    @Test
    void anUnexpectedRuntimeFailureStaysRetryableButNamesItsClass() {
        final GitHubContentsClient broken = r -> {
            throw new IllegalStateException();
        };

        final TarballDownloadDecision decision = new TarballDownloader(broken).download(ref());

        assertThat(decision).isInstanceOf(Retryable.class);
        assertThat(((Retryable) decision).reason()).contains("IllegalStateException");
    }

    @Test
    void serviceTokenCredentialsNotConfiguredAreRejectedWithoutLeakingTheCause() {
        final GitHubContentsClient unconfigured = r -> {
            throw (ServiceTokenUnavailableException) new ServiceTokenUnavailableException()
                    .initCause(new IllegalArgumentException("client-secret is blank at https://users.internal"));
        };

        final TarballDownloadDecision decision = new TarballDownloader(unconfigured).download(ref());

        assertThat(decision).isInstanceOfSatisfying(Rejected.class, rejected -> {
            assertThat(rejected.kind()).isEqualTo(RejectKind.INVALID);
            assertThat(rejected.reason()).doesNotContain("client-secret").doesNotContain("users.internal");
        });
    }

    @Test
    void otherServiceTokenFailuresAreRetryableWithAGenericReason() {
        final GitHubContentsClient unavailable = r -> {
            throw new ServiceTokenUnavailableException();
        };

        final TarballDownloadDecision decision = new TarballDownloader(unavailable).download(ref());

        assertThat(decision).isInstanceOfSatisfying(Retryable.class, retryable -> {
            assertThat(retryable.reason()).doesNotContain("ServiceTokenUnavailableException");
            assertThat(retryable.retryAfterSeconds()).isNull();
        });
    }

    @Test
    void permanentRowMarksInfraFailedNeverZero() {
        client.setMode(Mode.PERMANENT_FAILURE);

        final TarballDownloadDecision decision = download();

        assertThat(decision).isInstanceOf(Rejected.class);
        assertThat(((Rejected) decision).kind()).isEqualTo(RejectKind.NOT_FOUND);
    }

    @Test
    void oversizedRowIsRejectedBySize() {
        client.setMode(Mode.TOO_LARGE);

        final TarballDownloadDecision decision = download();

        assertThat(decision).isInstanceOf(Rejected.class);
        assertThat(((Rejected) decision).kind()).isEqualTo(RejectKind.TOO_LARGE);
    }

    @Test
    void invalidRequestRowIsRejectedAsInvalid() {
        client.setMode(Mode.INVALID_REQUEST);

        final TarballDownloadDecision decision = download();

        assertThat(decision).isInstanceOf(Rejected.class);
        assertThat(((Rejected) decision).kind()).isEqualTo(RejectKind.INVALID);
    }

    @Test
    void anUnexpectedFailureIsTreatedAsRetryable() {
        client.setMode(Mode.UNEXPECTED_FAILURE);

        assertThat(download()).isInstanceOf(Retryable.class);
    }

    @Test
    void aNullClientIsRejected() {
        assertThatThrownBy(() -> new TarballDownloader(null))
                .isInstanceOf(NullPointerException.class);
    }
}