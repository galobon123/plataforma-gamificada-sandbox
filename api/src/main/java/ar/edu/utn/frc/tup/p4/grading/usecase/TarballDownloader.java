package ar.edu.utn.frc.tup.p4.grading.usecase;

import ar.edu.utn.frc.tup.p4.authz.ServiceTokenUnavailableException;
import ar.edu.utn.frc.tup.p4.executions.domain.RepoRef;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GitHubContentsClient;
import ar.edu.utn.frc.tup.p4.grading.domain.port.PermanentDownloadException;
import ar.edu.utn.frc.tup.p4.grading.domain.port.TarballTooLargeDownloadException;
import ar.edu.utn.frc.tup.p4.grading.domain.port.TransientDownloadException;
import ar.edu.utn.frc.tup.p4.grading.usecase.TarballDownloadDecision.Downloaded;
import ar.edu.utn.frc.tup.p4.grading.usecase.TarballDownloadDecision.Rejected;
import ar.edu.utn.frc.tup.p4.grading.usecase.TarballDownloadDecision.RejectKind;
import ar.edu.utn.frc.tup.p4.grading.usecase.TarballDownloadDecision.Retryable;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Downloads one tarball and maps the spec error table (E1, HU-1.2-T3):
 * transient keeps the job PENDING (retryable), permanent marks INFRA_FAILED
 * (never a zero grade), oversized is its own rejection. The client obtains the
 * token internally (T2), so this layer only decides. Pure application logic.
 */
public final class TarballDownloader {

    /** Class logger. */
    private static final Logger LOG = LoggerFactory.getLogger(TarballDownloader.class);

    /** Output port to GitHub for the contents. */
    private final GitHubContentsClient client;

    /**
     * @param gitHubContentsClient the tarball client
     */
    public TarballDownloader(final GitHubContentsClient gitHubContentsClient) {
        this.client = Objects.requireNonNull(gitHubContentsClient, "gitHubContentsClient");
    }

    /**
     * Downloads the tarball of one ref and maps the outcome to the error map.
     *
     * @param ref the repository and commit to fetch
     * @return the decision for the coordinator
     */
    public TarballDownloadDecision download(final RepoRef ref) {
        return download(ref, null);
    }

    /** Downloads one repository using the organization stored on its grading job.
     * @param ref repository ref to download
     * @param organizationId persisted job organization
     * @return decision for the coordinator
     */
    public TarballDownloadDecision download(final RepoRef ref, final UUID organizationId) {
        try {
            return new Downloaded(client.fetchTarball(ref, organizationId));
        } catch (final TransientDownloadException ex) {
            return new Retryable(ex.getMessage(), ex.getRetryAfterSeconds());
        } catch (final TarballTooLargeDownloadException ex) {
            return new Rejected(RejectKind.TOO_LARGE, ex.getMessage());
        } catch (final PermanentDownloadException ex) {
            return new Rejected(rejectKindOf(ex), ex.getMessage());
        } catch (final ServiceTokenUnavailableException ex) {
            return decisionOf(ex, ref);
        } catch (final RuntimeException ex) {
            // Not a port failure, likely a defect: keep the stack and the class.
            LOG.warn("Unexpected failure downloading {}; treated as retryable", ref, ex);
            return new Retryable(ex.toString(), null);
        }
    }

    /**
     * Classifies a service token failure. Blank credentials (our lazy provider's cause) will not fix themselves, so
     * they are rejected. The starter wraps every other failure in a bare exception without cause or HTTP status, so a
     * rejected grant cannot be told from an outage and is retried; both paths use a generic message because the
     * cause may quote credentials or URLs.
     *
     * @param failure the service token failure
     * @param ref the repository being downloaded
     * @return rejection when credentials are not configured, otherwise retryable
     */
    private static TarballDownloadDecision decisionOf(final ServiceTokenUnavailableException failure,
            final RepoRef ref) {
        if (failure.getCause() instanceof IllegalArgumentException) {
            return new Rejected(RejectKind.INVALID, "Service token credentials are not configured");
        }
        LOG.warn("Service token unavailable downloading {}; treated as retryable", ref);
        return new Retryable("Service token unavailable", null);
    }

    /**
     * Reads the reject kind from the cause chain: an invalid request surfaces
     * wrapped in a permanent failure by the adapter.
     *
     * @param failure the permanent failure from the port
     * @return the reject kind for the failure
     */
    private static RejectKind rejectKindOf(final PermanentDownloadException failure) {
        Throwable cursor = failure.getCause();
        while (cursor != null) {
            if (cursor instanceof IllegalArgumentException) {
                return RejectKind.INVALID;
            }
            cursor = cursor.getCause();
        }
        return RejectKind.NOT_FOUND;
    }
}
