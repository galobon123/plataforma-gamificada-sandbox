package ar.edu.utn.frc.tup.p4.grading.usecase;

import ar.edu.utn.frc.tup.p4.executions.domain.RepoRef;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GitHubContentsClient;
import ar.edu.utn.frc.tup.p4.grading.domain.port.PermanentDownloadException;
import ar.edu.utn.frc.tup.p4.grading.domain.port.TransientDownloadException;
import ar.edu.utn.frc.tup.p4.grading.usecase.TarballDownloadDecision.Downloaded;
import ar.edu.utn.frc.tup.p4.grading.usecase.TarballDownloadDecision.Rejected;
import ar.edu.utn.frc.tup.p4.grading.usecase.TarballDownloadDecision.RejectKind;
import ar.edu.utn.frc.tup.p4.grading.usecase.TarballDownloadDecision.Retryable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("TarballDownloader and TarballDownloadDecision boundary tests")
class TarballDownloaderBoundaryTest {

    private static final RepoRef VALID_REF = new RepoRef("owner/repo", "1234567890abcdef1234567890abcdef12345678");

    @Nested
    @DisplayName("Download outcomes and decision model")
    class DownloadDecisions {

        @Test
        void emptyTarballReturnedSuccessfully() {
            GitHubContentsClient client = ref -> new byte[0];
            TarballDownloader downloader = new TarballDownloader(client);

            TarballDownloadDecision decision = downloader.download(VALID_REF);
            assertThat(decision).isInstanceOf(Downloaded.class);
            assertThat(((Downloaded) decision).tarball()).isEmpty();
        }

        @ParameterizedTest
        @ValueSource(longs = {0L, Long.MAX_VALUE})
        void transientFailureWithVariousRetryAfterSecsPreserved(long seconds) {
            GitHubContentsClient client = ref -> {
                throw new TransientDownloadException("rate limited", 429, seconds);
            };
            TarballDownloader downloader = new TarballDownloader(client);

            TarballDownloadDecision decision = downloader.download(VALID_REF);
            assertThat(decision).isInstanceOf(Retryable.class);
            Retryable retryable = (Retryable) decision;
            assertThat(retryable.retryAfterSeconds()).isEqualTo(seconds);
        }

        @Test
        void permanentFailureWithoutNestedCauseMappedToNotFound() {
            GitHubContentsClient client = ref -> {
                throw new PermanentDownloadException("repo not found: 404", null);
            };
            TarballDownloader downloader = new TarballDownloader(client);

            TarballDownloadDecision decision = downloader.download(VALID_REF);
            assertThat(decision).isInstanceOf(Rejected.class);
            Rejected rejected = (Rejected) decision;
            assertThat(rejected.kind()).isEqualTo(RejectKind.NOT_FOUND);
            assertThat(rejected.reason()).contains("404");
        }

        @Test
        void permanentFailureWithOtherDeepCauseMappedToNotFound() {
            // Documents today's behavior: GitHubContentsClientHttp.classify turns every non-2xx/429/5xx status,
            // a 401 from a rejected token included, into PermanentDownloadException, so it surfaces as NOT_FOUND.
            Throwable rootCause = new IOException("connection refused by remote");
            GitHubContentsClient client = ref -> {
                throw new PermanentDownloadException("auth failed: 401", rootCause);
            };
            TarballDownloader downloader = new TarballDownloader(client);

            TarballDownloadDecision decision = downloader.download(VALID_REF);
            assertThat(decision).isInstanceOf(Rejected.class);
            Rejected rejected = (Rejected) decision;
            assertThat(rejected.kind()).isEqualTo(RejectKind.NOT_FOUND);
        }
    }
}
